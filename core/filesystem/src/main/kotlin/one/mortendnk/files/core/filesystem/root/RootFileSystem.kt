/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Replaces the "root" provider of Material Files (Copyright (c) 2019 Hai Zhang). See
 * docs/audit/root.md: no shell commands are built from paths anywhere.
 */

package one.mortendnk.files.core.filesystem.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import one.mortendnk.files.core.filesystem.Capabilities
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.SpaceInfo
import one.mortendnk.files.core.filesystem.WriteMode
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * File operations in a privileged process. On Android this is libsu's RootService: a separate
 * process started with `su` that serves java.io/nio calls over Binder. Paths travel as Binder
 * strings and are never parsed by a shell, so there is nothing to inject into.
 */
interface RootBackend {
    fun file(path: String): File
    fun isSymlink(file: File): Boolean
    fun symlinkTarget(file: File): String?
    fun input(file: File): InputStream
    fun output(file: File, append: Boolean): OutputStream
    fun createSymlink(link: File, target: String): Boolean
    /** rename(2) semantics: atomic, replaces an existing file at [to]. */
    fun rename(from: File, to: File): Boolean = from.renameTo(to)
}

/** Whole-device access for rooted devices. Only mounted when the user enabled root in settings. */
class RootFileSystem(
    private val backend: RootBackend,
    override val id: FileSystemId = FileSystemId.Root,
) : FileSystem {

    override val capabilities = Capabilities(symlinks = true, atomicReplace = true)

    private suspend fun <T> io(path: String, block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: FsException) {
            throw e
        } catch (e: SecurityException) {
            throw FsException.AccessDenied(path, e)
        } catch (e: IOException) {
            throw FsException.Generic(e.message ?: "I/O error", e)
        } catch (e: RuntimeException) {
            // Binder failures (root process killed, su revoked) surface as runtime exceptions.
            throw FsException.ConnectionLost(e)
        }
    }

    private fun existing(path: String): File {
        val f = backend.file(path)
        if (!f.exists() && !backend.isSymlink(f)) throw FsException.NotFound(path)
        return f
    }

    /** Works out why a java.io call returned false. */
    private fun failure(path: String, f: File): FsException {
        val parent = f.parentFile
        return when {
            parent != null && !parent.exists() -> FsException.NotFound(parent.path)
            parent != null && !parent.isDirectory -> FsException.NotADirectory(parent.path)
            parent != null && !parent.canWrite() -> FsException.AccessDenied(path)
            else -> FsException.Generic("Operation failed: $path")
        }
    }

    private fun entry(path: String, f: File, followLinks: Boolean): FileEntry {
        val link = backend.isSymlink(f)
        val targetType = if (link) {
            when {
                f.isDirectory -> EntryType.DIRECTORY
                f.isFile -> EntryType.FILE
                f.exists() -> EntryType.OTHER
                else -> null
            }
        } else null
        val type = when {
            link && !followLinks -> EntryType.SYMLINK
            link -> targetType ?: EntryType.SYMLINK
            f.isDirectory -> EntryType.DIRECTORY
            f.isFile -> EntryType.FILE
            else -> EntryType.OTHER
        }
        return FileEntry(
            path = FsPath(id, path),
            type = type,
            size = if (type == EntryType.DIRECTORY) 0 else f.length(),
            lastModified = f.lastModified(),
            symlinkTarget = if (link) backend.symlinkTarget(f) else null,
            targetType = targetType,
        )
    }

    override suspend fun stat(path: String, followLinks: Boolean): FileEntry = io(path) {
        entry(path, existing(path), followLinks)
    }

    override suspend fun list(path: String): List<FileEntry> = io(path) {
        val dir = existing(path)
        if (!dir.isDirectory) throw FsException.NotADirectory(path)
        val names = dir.list() ?: throw FsException.AccessDenied(path)
        names.mapNotNull { name ->
            val child = runCatching { FsPath(id, path).child(name) }.getOrNull() ?: return@mapNotNull null
            runCatching { entry(child.path, backend.file(child.path), followLinks = false) }.getOrNull()
        }
    }

    override suspend fun openRead(path: String, offset: Long): InputStream = io(path) {
        val f = existing(path)
        if (f.isDirectory) throw FsException.IsADirectory(path)
        if (!f.canRead()) throw FsException.AccessDenied(path)
        val stream = backend.input(f)
        var left = offset
        while (left > 0) {
            val n = stream.skip(left)
            if (n <= 0) break
            left -= n
        }
        stream
    }

    override suspend fun openWrite(path: String, mode: WriteMode): OutputStream = io(path) {
        val f = backend.file(path)
        if (f.isDirectory) throw FsException.IsADirectory(path)
        when (mode) {
            // createNewFile() is O_CREAT|O_EXCL: atomic, no race with a concurrent creator.
            WriteMode.CREATE_NEW -> if (!f.createNewFile()) {
                throw if (f.exists() || backend.isSymlink(f)) FsException.AlreadyExists(path) else failure(path, f)
            }
            else -> if (!f.exists()) {
                val parent = f.parentFile
                if (parent != null && !parent.isDirectory) throw FsException.NotFound(parent.path)
            }
        }
        backend.output(f, append = mode == WriteMode.APPEND)
    }

    override suspend fun createDirectory(path: String) = io(path) {
        val f = backend.file(path)
        if (f.exists() || backend.isSymlink(f)) throw FsException.AlreadyExists(path)
        if (!f.mkdir()) throw failure(path, f)
    }

    override suspend fun delete(path: String) = io(path) {
        val f = existing(path)
        if (f.isDirectory && !backend.isSymlink(f) && !f.list().isNullOrEmpty()) throw FsException.DirectoryNotEmpty(path)
        if (!f.delete()) throw failure(path, f)
    }

    override suspend fun rename(from: String, to: String, replace: Boolean) = io(from) {
        val src = existing(from)
        val dst = backend.file(to)
        val caseOnly = from.equals(to, ignoreCase = true) && from != to
        if (!caseOnly && (dst.exists() || backend.isSymlink(dst))) {
            if (!replace) throw FsException.AlreadyExists(to)
            if (dst.isDirectory && !backend.isSymlink(dst)) throw FsException.IsADirectory(to)
        }
        if (!backend.rename(src, dst)) throw failure(to, dst)
    }

    override suspend fun setLastModified(path: String, millis: Long) = io(path) {
        if (!existing(path).setLastModified(millis)) throw FsException.AccessDenied(path)
    }

    override suspend fun createSymlink(link: String, target: String) = io(link) {
        val f = backend.file(link)
        if (f.exists() || backend.isSymlink(f)) throw FsException.AlreadyExists(link)
        if (!backend.createSymlink(f, target)) throw failure(link, f)
    }

    override suspend fun space(path: String): SpaceInfo? = io(path) {
        val f = backend.file(path)
        SpaceInfo(total = f.totalSpace, free = f.freeSpace, usable = f.usableSpace)
    }
}
