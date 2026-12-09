/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

enum class EntryType { FILE, DIRECTORY, SYMLINK, OTHER }

/** POSIX permission bits (lower 12 bits of st_mode) plus owner, where the provider knows them. */
data class PosixInfo(
    val mode: Int,
    val owner: String? = null,
    val group: String? = null,
    val uid: Int? = null,
    val gid: Int? = null,
)

/** One directory entry with the attributes every provider can deliver. */
data class FileEntry(
    val path: FsPath,
    val type: EntryType,
    val size: Long,
    /** Milliseconds since epoch, or 0 if unknown. */
    val lastModified: Long,
    val isHidden: Boolean = path.name.startsWith("."),
    /** Target of a symlink, if [type] is [EntryType.SYMLINK] or the entry was reached through one. */
    val symlinkTarget: String? = null,
    /** Type of the link target if this is a symlink and the target could be resolved. */
    val targetType: EntryType? = null,
    val posix: PosixInfo? = null,
    val mimeType: String? = null,
    val creationTime: Long? = null,
    val lastAccessTime: Long? = null,
) {
    val name: String get() = path.name
    val isDirectory: Boolean get() = type == EntryType.DIRECTORY || (type == EntryType.SYMLINK && targetType == EntryType.DIRECTORY)
    val isFile: Boolean get() = type == EntryType.FILE || (type == EntryType.SYMLINK && targetType == EntryType.FILE)
}

enum class WriteMode {
    /** Fail with [FsException.AlreadyExists] if the file exists. */
    CREATE_NEW,
    /** Create or truncate. */
    OVERWRITE,
    /** Create or append at the end. */
    APPEND,
}

data class SpaceInfo(val total: Long, val free: Long, val usable: Long = free)

/** What a provider supports; the UI hides actions that a file system cannot do. */
data class Capabilities(
    val readOnly: Boolean = false,
    val append: Boolean = true,
    val symlinks: Boolean = false,
    val posixPermissions: Boolean = false,
    val setLastModified: Boolean = true,
    /** Server side copy within the file system (otherwise copy streams the bytes). */
    val nativeCopy: Boolean = false,
    /** Atomic rename that may replace an existing target. */
    val atomicReplace: Boolean = false,
    /** Deleted files can go to the Android system trash (MediaStore). */
    val systemTrash: Boolean = false,
    val randomAccessRead: Boolean = true,
)

/** An input stream that can also tell its total length (if known), used for streaming viewers. */
interface SeekableSource : Closeable {
    val size: Long
    /** Opens a stream starting at [offset]. Each call returns an independent stream. */
    fun openAt(offset: Long): InputStream
}

/**
 * A mounted file system. All methods are blocking-free `suspend` functions that switch to an IO
 * dispatcher internally and respect coroutine cancellation; streams returned must be closed by the
 * caller. Implementations must never leave connections or handles open after an exception.
 *
 * Paths passed in are plain path strings ([FsPath.path]) of this file system.
 */
interface FileSystem : Closeable {
    val id: FileSystemId
    val capabilities: Capabilities

    /** Root of this file system as seen by the UI (for SMB: the list of shares at "/"). */
    val root: FsPath get() = FsPath(id, "/")

    suspend fun stat(path: String, followLinks: Boolean = true): FileEntry

    suspend fun exists(path: String): Boolean = try {
        stat(path, followLinks = false); true
    } catch (e: FsException.NotFound) {
        false
    }

    suspend fun list(path: String): List<FileEntry>

    suspend fun openRead(path: String, offset: Long = 0): InputStream

    suspend fun openWrite(path: String, mode: WriteMode): OutputStream

    suspend fun createDirectory(path: String)

    /** Deletes a file, a symlink (not its target) or an empty directory. */
    suspend fun delete(path: String)

    /** Renames/moves within this file system. Fails if [to] exists unless [replace] is true. */
    suspend fun rename(from: String, to: String, replace: Boolean = false)

    /** Server side copy of a single file. Only called if [Capabilities.nativeCopy] is set. */
    suspend fun copyFile(from: String, to: String, replace: Boolean): Unit =
        throw FsException.Unsupported("copy")

    suspend fun setLastModified(path: String, millis: Long): Unit = Unit

    suspend fun setPermissions(path: String, mode: Int): Unit = throw FsException.Unsupported("chmod")

    suspend fun createSymlink(link: String, target: String): Unit = throw FsException.Unsupported("symlink")

    suspend fun space(path: String): SpaceInfo? = null

    /** Opens a seekable source for streaming playback. Default: reopen the stream at an offset. */
    suspend fun openSeekable(path: String): SeekableSource {
        val size = stat(path).size
        val fs = this
        return object : SeekableSource {
            override val size: Long = size
            override fun openAt(offset: Long): InputStream =
                kotlinx.coroutines.runBlocking { fs.openRead(path, offset) }
            override fun close() = Unit
        }
    }

    override fun close() = Unit
}
