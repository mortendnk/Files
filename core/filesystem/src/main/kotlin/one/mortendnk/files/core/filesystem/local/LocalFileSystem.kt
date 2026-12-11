/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Replaces the "linux" provider of Material Files (Copyright (c) 2018 Hai Zhang), which used a JNI
 * syscall layer and the retrofile java.nio.file backport. With minSdk 26 the platform's own
 * java.nio.file implementation covers everything that layer did; see docs/audit/linux.md.
 */

package one.mortendnk.files.core.filesystem.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import one.mortendnk.files.core.filesystem.Capabilities
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.PosixInfo
import one.mortendnk.files.core.filesystem.SpaceInfo
import one.mortendnk.files.core.filesystem.WriteMode
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFileAttributes
import java.nio.file.attribute.PosixFilePermission

/** Receives local paths whose content changed, so that MediaStore can be updated. */
fun interface LocalChangeListener {
    fun onChanged(paths: List<String>)
}

/**
 * Local storage through the platform's java.nio.file. Works identically on the JVM, which is what
 * lets the contract tests run without a device.
 */
class LocalFileSystem(
    private val changeListener: LocalChangeListener = LocalChangeListener { },
    override val id: FileSystemId = FileSystemId.Local,
) : FileSystem {

    override val capabilities = Capabilities(
        symlinks = true,
        posixPermissions = true,
        // Streamed copy instead of Files.copy: cancellable and with progress.
        nativeCopy = false,
        atomicReplace = true,
        systemTrash = id == FileSystemId.Local,
    )

    private fun p(path: String): Path = Paths.get(path)

    override suspend fun stat(path: String, followLinks: Boolean): FileEntry = io(path) {
        entryOf(FsPath(id, path), p(path), followLinks)
    }

    override suspend fun list(path: String): List<FileEntry> = io(path) {
        val dir = p(path)
        if (!Files.isDirectory(dir)) {
            if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) throw FsException.NotFound(path)
            throw FsException.NotADirectory(path)
        }
        val parent = FsPath(id, path)
        val result = ArrayList<FileEntry>()
        Files.newDirectoryStream(dir).use { stream ->
            for (child in stream) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val name = child.fileName.toString()
                // A file name the kernel accepted can still be unusable (e.g. invalid UTF-8
                // decoded with replacement chars); skip instead of failing the whole listing.
                val childPath = runCatching { parent.child(name) }.getOrNull() ?: continue
                result += try {
                    entryOf(childPath, child, followLinks = false)
                } catch (e: FsException.NotFound) {
                    continue // Deleted while listing.
                }
            }
        }
        result
    }

    override suspend fun openRead(path: String, offset: Long): InputStream = io(path) {
        val file = p(path)
        if (Files.isDirectory(file)) throw FsException.IsADirectory(path)
        val channel = Files.newByteChannel(file, StandardOpenOption.READ)
        try {
            if (offset > 0) channel.position(offset)
            val input = Channels.newInputStream(channel)
            // Errors while reading (I/O error, removed card) arrive as FsException like everything else.
            object : java.io.FilterInputStream(input) {
                override fun read(): Int = mapped { input.read() }
                override fun read(b: ByteArray, off: Int, len: Int): Int = mapped { input.read(b, off, len) }
                override fun skip(n: Long): Long = mapped { input.skip(n) }
                private inline fun <T> mapped(block: () -> T): T = try { block() } catch (e: IOException) { throw mapException(e, path) }
            }
        } catch (e: Throwable) {
            channel.close()
            throw e
        }
    }

    override suspend fun openWrite(path: String, mode: WriteMode): OutputStream = io(path) {
        val file = p(path)
        if (Files.isDirectory(file)) throw FsException.IsADirectory(path)
        val options = when (mode) {
            WriteMode.CREATE_NEW -> arrayOf(StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW)
            WriteMode.OVERWRITE -> arrayOf(StandardOpenOption.WRITE, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)
            WriteMode.APPEND -> arrayOf(StandardOpenOption.WRITE, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        }
        val out = Files.newOutputStream(file, *options)
        object : java.io.FilterOutputStream(out) {
            private var closed = false
            // A full volume (ENOSPC) or I/O error while writing becomes FsException.NoSpace etc.
            override fun write(b: ByteArray, off: Int, len: Int) = mapped { out.write(b, off, len) }
            override fun write(b: Int) = mapped { out.write(b) }
            override fun flush() = mapped { out.flush() }
            private inline fun mapped(block: () -> Unit) = try { block() } catch (e: IOException) { throw mapException(e, path) }
            override fun close() {
                if (closed) return
                closed = true
                try {
                    super.close()
                } catch (e: IOException) {
                    throw mapException(e, path)
                }
                changeListener.onChanged(listOf(path))
            }
        }
    }

    override suspend fun createDirectory(path: String) = io(path) {
        Files.createDirectory(p(path))
        Unit
    }

    override suspend fun delete(path: String) = io(path) {
        Files.delete(p(path))
        changeListener.onChanged(listOf(path))
    }

    override suspend fun rename(from: String, to: String, replace: Boolean) = io(from) {
        val target = p(to)
        if (!replace && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw FsException.AlreadyExists(to)
        val options = if (replace) {
            arrayOf(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else {
            arrayOf(StandardCopyOption.ATOMIC_MOVE)
        }
        try {
            Files.move(p(from), target, *options)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            // Different mount points (e.g. internal storage -> SD card): caller falls back to copy.
            throw FsException.Unsupported("atomic move across devices")
        }
        changeListener.onChanged(listOf(from, to))
    }

    override suspend fun copyFile(from: String, to: String, replace: Boolean) = io(from) {
        val options = buildList<java.nio.file.CopyOption> {
            add(StandardCopyOption.COPY_ATTRIBUTES)
            add(LinkOption.NOFOLLOW_LINKS)
            if (replace) add(StandardCopyOption.REPLACE_EXISTING)
        }.toTypedArray()
        Files.copy(p(from), p(to), *options)
        changeListener.onChanged(listOf(to))
    }

    override suspend fun setLastModified(path: String, millis: Long) = io(path) {
        Files.setLastModifiedTime(p(path), FileTime.fromMillis(millis))
        Unit
    }

    override suspend fun setPermissions(path: String, mode: Int) = io(path) {
        Files.setPosixFilePermissions(p(path), modeToPermissions(mode))
        Unit
    }

    override suspend fun createSymlink(link: String, target: String) = io(link) {
        Files.createSymbolicLink(p(link), Paths.get(target))
        Unit
    }

    override suspend fun space(path: String): SpaceInfo? = withContext(Dispatchers.IO) {
        val f = File(path)
        val total = f.totalSpace
        if (total == 0L) null else SpaceInfo(total = total, free = f.freeSpace, usable = f.usableSpace)
    }

    private fun entryOf(fsPath: FsPath, file: Path, followLinks: Boolean): FileEntry {
        val linkOptions = if (followLinks) emptyArray() else arrayOf(LinkOption.NOFOLLOW_LINKS)
        val attrs: BasicFileAttributes = try {
            Files.readAttributes(file, PosixFileAttributes::class.java, *linkOptions)
        } catch (e: UnsupportedOperationException) {
            Files.readAttributes(file, BasicFileAttributes::class.java, *linkOptions)
        }
        val type = when {
            attrs.isSymbolicLink -> EntryType.SYMLINK
            attrs.isDirectory -> EntryType.DIRECTORY
            attrs.isRegularFile -> EntryType.FILE
            else -> EntryType.OTHER
        }
        var symlinkTarget: String? = null
        var targetType: EntryType? = null
        var size = attrs.size()
        if (type == EntryType.SYMLINK) {
            symlinkTarget = runCatching { Files.readSymbolicLink(file).toString() }.getOrNull()
            runCatching { Files.readAttributes(file, BasicFileAttributes::class.java) }.getOrNull()?.let {
                targetType = when {
                    it.isDirectory -> EntryType.DIRECTORY
                    it.isRegularFile -> EntryType.FILE
                    else -> EntryType.OTHER
                }
                size = it.size()
            }
        }
        val posix = (attrs as? PosixFileAttributes)?.let {
            PosixInfo(
                mode = permissionsToMode(it.permissions()),
                owner = runCatching { it.owner().name }.getOrNull(),
                group = runCatching { it.group().name }.getOrNull(),
            )
        }
        return FileEntry(
            path = fsPath,
            type = type,
            size = if (type == EntryType.DIRECTORY) 0 else size,
            lastModified = attrs.lastModifiedTime().toMillis(),
            symlinkTarget = symlinkTarget,
            targetType = targetType,
            posix = posix,
            creationTime = attrs.creationTime()?.toMillis(),
            lastAccessTime = attrs.lastAccessTime()?.toMillis(),
        )
    }

    private suspend inline fun <T> io(path: String, crossinline block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: FsException) {
                throw e
            } catch (e: IOException) {
                throw mapException(e, path)
            } catch (e: SecurityException) {
                throw FsException.AccessDenied(path, e)
            }
        }

    companion object {
        fun mapException(e: IOException, path: String): FsException = when (e) {
            is FsException -> e
            is NoSuchFileException -> FsException.NotFound(e.file ?: path, e)
            is FileAlreadyExistsException -> FsException.AlreadyExists(e.file ?: path, e)
            is AccessDeniedException -> FsException.AccessDenied(e.file ?: path, e)
            is DirectoryNotEmptyException -> FsException.DirectoryNotEmpty(e.file ?: path, e)
            is NotDirectoryException -> FsException.NotADirectory(e.file ?: path)
            is FileSystemException -> mapErrnoMessage(e, path)
            else -> if (e.message?.contains("ENOSPC") == true || e.message?.contains("No space left") == true) {
                FsException.NoSpace(e)
            } else {
                FsException.Generic(e.message ?: e.javaClass.simpleName, e)
            }
        }

        private fun mapErrnoMessage(e: FileSystemException, path: String): FsException {
            val reason = e.reason ?: e.message ?: ""
            return when {
                "No space left" in reason || "ENOSPC" in reason -> FsException.NoSpace(e)
                "Read-only" in reason || "EROFS" in reason -> FsException.ReadOnly(path)
                "Permission denied" in reason || "EACCES" in reason || "EPERM" in reason ->
                    FsException.AccessDenied(path, e)
                "Is a directory" in reason || "EISDIR" in reason -> FsException.IsADirectory(path)
                "File name too long" in reason || "ENAMETOOLONG" in reason -> FsException.InvalidName(path)
                else -> FsException.Generic(reason.ifEmpty { e.javaClass.simpleName }, e)
            }
        }

        private val permissionBits = listOf(
            PosixFilePermission.OWNER_READ to 0b100_000_000,
            PosixFilePermission.OWNER_WRITE to 0b010_000_000,
            PosixFilePermission.OWNER_EXECUTE to 0b001_000_000,
            PosixFilePermission.GROUP_READ to 0b000_100_000,
            PosixFilePermission.GROUP_WRITE to 0b000_010_000,
            PosixFilePermission.GROUP_EXECUTE to 0b000_001_000,
            PosixFilePermission.OTHERS_READ to 0b000_000_100,
            PosixFilePermission.OTHERS_WRITE to 0b000_000_010,
            PosixFilePermission.OTHERS_EXECUTE to 0b000_000_001,
        )

        fun permissionsToMode(perms: Set<PosixFilePermission>): Int =
            permissionBits.filter { it.first in perms }.sumOf { it.second }

        fun modeToPermissions(mode: Int): Set<PosixFilePermission> =
            permissionBits.filter { mode and it.second != 0 }.map { it.first }.toSet()
    }
}
