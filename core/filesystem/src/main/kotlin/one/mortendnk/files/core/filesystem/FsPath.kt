/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem

import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer

/**
 * Identifies one mounted file system. Every [FsPath] belongs to exactly one file system; the
 * path string inside is always an absolute, normalized POSIX path within that file system.
 */
sealed interface FileSystemId {
    /** The device's own file system, accessed with the app's permissions. */
    data object Local : FileSystemId

    /** The device's file system accessed through a root shell (libsu). */
    data object Root : FileSystemId

    /** A saved network connection (SMB, SFTP, FTP(S), WebDAV). */
    data class Remote(val connectionId: Long) : FileSystemId

    /** The inside of an archive file, which itself lives somewhere else. */
    data class Archive(val archiveFile: FsPath) : FileSystemId

    /** A tree granted through the Storage Access Framework (`content://` tree URI). */
    data class Document(val treeUri: String) : FileSystemId
}

/**
 * A location: a file system plus an absolute, normalized path inside it.
 *
 * Paths are kept as plain strings with `/` separators instead of `java.nio.file.Path` so that the
 * same type works for every provider (including SMB, which has no POSIX root) and can be
 * serialized into navigation routes without loss.
 */
data class FsPath(val fs: FileSystemId, val path: String) {

    init {
        require(path.startsWith("/")) { "Path must be absolute: $path" }
        require(path == "/" || !path.endsWith("/")) { "Path must not end with '/': $path" }
        require('\u0000' !in path) { "Path must not contain NUL" }
    }

    val isRoot: Boolean get() = path == "/"

    /** Last path segment, or "" for the root. */
    val name: String get() = if (isRoot) "" else path.substringAfterLast('/')

    val parent: FsPath?
        get() = when {
            isRoot -> null
            else -> FsPath(fs, path.substringBeforeLast('/').ifEmpty { "/" })
        }

    val segments: List<String> get() = if (isRoot) emptyList() else path.substring(1).split('/')

    /**
     * Resolves a single child [name]. The name is validated with [PathSafety.requireValidName], so
     * names from untrusted sources (server listings, archive entries, user input) can never escape
     * this directory.
     */
    fun child(name: String): FsPath {
        PathSafety.requireValidName(name)
        return FsPath(fs, if (isRoot) "/$name" else "$path/$name")
    }

    /** True if this path is [other] or lies below it (same file system). */
    fun isWithin(other: FsPath): Boolean =
        fs == other.fs && (other.isRoot || path == other.path || path.startsWith(other.path + "/"))

    /** Serialized form used in navigation routes and the database. Round-trips via [parse]. */
    fun serialize(): String = "${serializeFs(fs)}|${encode(path)}"

    override fun toString(): String = serialize()

    companion object {
        fun local(path: String): FsPath = FsPath(FileSystemId.Local, normalize(path))

        /**
         * Normalizes an absolute path: collapses repeated slashes, removes "." segments and
         * resolves ".." lexically without ever going above the root.
         */
        fun normalize(path: String): String {
            require(path.startsWith("/")) { "Path must be absolute: $path" }
            val out = ArrayDeque<String>()
            for (segment in path.split('/')) {
                when (segment) {
                    "", "." -> Unit
                    ".." -> out.removeLastOrNull()
                    else -> out.addLast(segment)
                }
            }
            return "/" + out.joinToString("/")
        }

        fun parse(serialized: String): FsPath {
            val sep = serialized.lastIndexOf('|')
            require(sep > 0) { "Not a serialized path: $serialized" }
            return FsPath(parseFs(serialized.substring(0, sep)), decode(serialized.substring(sep + 1)))
        }

        private fun serializeFs(fs: FileSystemId): String = when (fs) {
            FileSystemId.Local -> "local"
            FileSystemId.Root -> "root"
            is FileSystemId.Remote -> "remote:${fs.connectionId}"
            is FileSystemId.Archive -> "archive:" + encode(fs.archiveFile.serialize())
            is FileSystemId.Document -> "doc:" + encode(fs.treeUri)
        }

        private fun parseFs(s: String): FileSystemId = when {
            s == "local" -> FileSystemId.Local
            s == "root" -> FileSystemId.Root
            s.startsWith("remote:") -> FileSystemId.Remote(s.removePrefix("remote:").toLong())
            s.startsWith("archive:") -> FileSystemId.Archive(parse(decode(s.removePrefix("archive:"))))
            s.startsWith("doc:") -> FileSystemId.Document(decode(s.removePrefix("doc:")))
            else -> throw IllegalArgumentException("Unknown file system: $s")
        }

        private fun encode(s: String) = URLEncoder.encode(s, Charsets.UTF_8.name())
        private fun decode(s: String) = URLDecoder.decode(s, Charsets.UTF_8.name())
    }
}

/** Name validation and containment checks for names coming from untrusted sources. */
object PathSafety {
    /** Linux NAME_MAX in bytes; most remote file systems have the same or a larger limit. */
    const val MAX_NAME_BYTES = 255

    fun isValidName(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\u0000' !in name &&
            name.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES

    fun requireValidName(name: String) {
        if (!isValidName(name)) throw FsException.InvalidName(name)
    }

    /**
     * Resolves a relative [entryPath] (for example an archive entry name or a path received from a
     * server) below [base]. Rejects absolute paths, `..` segments, backslash tricks and NUL, so the
     * result is guaranteed to lie within [base] ("zip slip" protection).
     */
    fun resolveContained(base: FsPath, entryPath: String): FsPath {
        val unified = entryPath.replace('\\', '/')
        if (unified.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(unified)) {
            throw FsException.UnsafePath(entryPath)
        }
        var result = base
        for (segment in unified.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> throw FsException.UnsafePath(entryPath)
                else -> {
                    if (!isValidName(segment)) throw FsException.UnsafePath(entryPath)
                    result = result.child(segment)
                }
            }
        }
        if (!result.isWithin(base)) throw FsException.UnsafePath(entryPath)
        return result
    }

    /** Names are compared in NFC so that NFD names coming from macOS servers match local ones. */
    fun normalizeName(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFC)
}
