/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Rewrite of the "archive" provider of Material Files (Copyright (c) 2018 Hai Zhang). Reading is
 * still done by libarchive; the index, path handling and limits are new. See docs/audit/archive.md.
 */

package one.mortendnk.files.core.filesystem.archive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import one.mortendnk.files.core.filesystem.Capabilities
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.PosixInfo
import one.mortendnk.files.core.filesystem.SeekableSource
import one.mortendnk.files.core.filesystem.WriteMode
import java.io.Closeable
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset

/** One header as the archive library reports it, before any validation. */
class RawArchiveEntry(
    /** Name exactly as stored, decoded with the chosen charset. Untrusted. */
    val name: String,
    val type: EntryType,
    /** Declared uncompressed size, or -1 if the format does not say. Untrusted. */
    val size: Long,
    val lastModified: Long,
    val mode: Int? = null,
    val symlinkTarget: String? = null,
    val encrypted: Boolean = false,
)

/** Sequential access to an archive: headers in order, data of the current entry. */
interface ArchiveReader : Closeable {
    fun next(): RawArchiveEntry?
    /** Data of the entry last returned by [next]. */
    fun data(): InputStream
}

fun interface ArchiveBackend {
    fun open(source: SeekableSource, passwords: List<String>, charset: Charset): ArchiveReader
}

/** Safety limits. Defaults are generous for real archives and stop decompression bombs early. */
data class ArchiveLimits(
    val maxEntries: Int = 500_000,
    val maxDepth: Int = 128,
    /** Total declared size above which the compression ratio is checked. */
    val ratioCheckAbove: Long = 4L * 1024 * 1024 * 1024,
    val maxRatio: Double = 1000.0,
)

/**
 * A read-only view into an archive file on any other file system.
 *
 * Security:
 * - Entry names are split on both "/" and "\", "." segments are dropped and any entry containing
 *   ".." or a name that [FsPath.child] rejects is left out of the index entirely (zip slip): it can
 *   never be listed, opened or extracted.
 * - Declared sizes are untrusted. Reading an entry stops with [FsException.Corrupt] as soon as it
 *   produces more data than declared, or more than the compression ratio allows when no size is
 *   declared. Archives whose declared content exceeds [ArchiveLimits.maxRatio] are refused with
 *   [FsException.ArchiveBomb] before any data is extracted.
 * - Passwords are only held in memory for this mount.
 */
class ArchiveFileSystem(
    override val id: FileSystemId.Archive,
    private val openSource: suspend () -> SeekableSource,
    private val backend: ArchiveBackend,
    private val passwords: List<String> = emptyList(),
    private val charset: Charset = Charsets.UTF_8,
    private val limits: ArchiveLimits = ArchiveLimits(),
) : FileSystem {

    override val capabilities = Capabilities(
        readOnly = true,
        append = false,
        setLastModified = false,
        randomAccessRead = false,
    )

    private class Node(val entry: FileEntry, val children: MutableMap<String, Node>? = null, val encrypted: Boolean = false)

    private class Index(val nodes: Map<String, Node>, val totalSize: Long, val skippedUnsafe: Int)

    private val mutex = Mutex()
    private var index: Index? = null
    private var compressedSize = 0L

    /** Number of entries left out because their names were unsafe (shown in the UI). */
    suspend fun skippedUnsafeEntries(): Int = index().skippedUnsafe

    /** Sum of declared entry sizes, used to check free space before extraction. */
    suspend fun uncompressedSize(): Long = index().totalSize

    private suspend fun index(): Index = mutex.withLock {
        index ?: withContext(Dispatchers.IO) { buildIndex() }.also { index = it }
    }

    private suspend fun <T> withReader(block: (ArchiveReader) -> T): T {
        val source = openSource()
        try {
            compressedSize = source.size
            val reader = try {
                backend.open(source, passwords, charset)
            } catch (e: Exception) {
                throw mapError(e)
            }
            return reader.use { r ->
                try {
                    block(r)
                } catch (e: FsException) {
                    throw e
                } catch (e: Exception) {
                    throw mapError(e)
                }
            }
        } finally {
            runCatching { source.close() }
        }
    }

    private fun mapError(e: Exception): FsException {
        val msg = e.message.orEmpty()
        return when {
            e is FsException -> e
            msg.contains("passphrase", true) && (msg.contains("incorrect", true) || msg.contains("wrong", true)) ->
                FsException.WrongPassword(id.archiveFile.path)
            msg.contains("passphrase", true) || msg.contains("encrypted", true) ->
                if (passwords.isEmpty()) FsException.PasswordRequired(id.archiveFile.path) else FsException.WrongPassword(id.archiveFile.path)
            else -> FsException.Corrupt(msg.ifEmpty { "Cannot read archive" }, e)
        }
    }

    /** Validated path inside the archive for a raw entry name, or null if the name is unsafe. */
    internal fun safePath(rawName: String): String? {
        val segments = rawName.split('/', '\\').filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty() || segments.size > limits.maxDepth) return null
        if (segments.any { it == ".." }) return null
        // Windows drive prefixes ("C:") are not valid names either; FsPath.child rejects the rest.
        if (segments.first().length == 2 && segments.first()[1] == ':') return null
        var p = FsPath(id, "/")
        for (s in segments) p = runCatching { p.child(s) }.getOrElse { return null }
        return p.path
    }

    private suspend fun buildIndex(): Index = withReader { reader ->
        val nodes = HashMap<String, Node>()
        val rootEntry = FileEntry(FsPath(id, "/"), EntryType.DIRECTORY, 0, 0)
        nodes["/"] = Node(rootEntry, LinkedHashMap())
        var total = 0L
        var count = 0
        var skipped = 0
        fun ensureDir(path: String): Node {
            nodes[path]?.let { if (it.children != null) return it }
            val parent = ensureDir(path.substringBeforeLast('/').ifEmpty { "/" })
            val node = Node(FileEntry(FsPath(id, path), EntryType.DIRECTORY, 0, 0), LinkedHashMap())
            nodes[path] = node
            parent.children!![path.substringAfterLast('/')] = node
            return node
        }
        while (true) {
            val raw = reader.next() ?: break
            if (++count > limits.maxEntries) throw FsException.ArchiveBomb(total, 0.0)
            val path = safePath(raw.name)
            if (path == null) {
                skipped++
                continue
            }
            if (raw.size > 0) total += raw.size
            val parent = ensureDir(path.substringBeforeLast('/').ifEmpty { "/" })
            val name = path.substringAfterLast('/')
            if (raw.type == EntryType.DIRECTORY) {
                val existing = nodes[path]
                val entry = FileEntry(FsPath(id, path), EntryType.DIRECTORY, 0, raw.lastModified, posix = raw.mode?.let { PosixInfo(it and 0xFFF) })
                val node = Node(entry, existing?.children ?: LinkedHashMap())
                nodes[path] = node
                parent.children!![name] = node
            } else {
                // A later file entry with the same name replaces the earlier one, as extraction tools do.
                if (nodes[path]?.children != null) {
                    skipped++
                    continue
                }
                val entry = FileEntry(
                    path = FsPath(id, path),
                    type = raw.type,
                    size = raw.size.coerceAtLeast(0),
                    lastModified = raw.lastModified,
                    symlinkTarget = raw.symlinkTarget,
                    posix = raw.mode?.let { PosixInfo(it and 0xFFF) },
                )
                val node = Node(entry, null, raw.encrypted)
                nodes[path] = node
                parent.children!![name] = node
            }
        }
        if (compressedSize > 0 && total > limits.ratioCheckAbove) {
            val ratio = total.toDouble() / compressedSize
            if (ratio > limits.maxRatio) throw FsException.ArchiveBomb(total, ratio)
        }
        Index(nodes, total, skipped)
    }

    override suspend fun stat(path: String, followLinks: Boolean): FileEntry =
        index().nodes[path]?.entry ?: throw FsException.NotFound(path)

    override suspend fun list(path: String): List<FileEntry> {
        val node = index().nodes[path] ?: throw FsException.NotFound(path)
        val children = node.children ?: throw FsException.NotADirectory(path)
        return children.values.map { it.entry }
    }

    override suspend fun openRead(path: String, offset: Long): InputStream {
        val node = index().nodes[path] ?: throw FsException.NotFound(path)
        if (node.children != null) throw FsException.IsADirectory(path)
        if (node.encrypted && passwords.isEmpty()) throw FsException.PasswordRequired(id.archiveFile.path)
        val declared = node.entry.size
        val source = openSource()
        val reader = try {
            backend.open(source, passwords, charset)
        } catch (e: Exception) {
            runCatching { source.close() }
            throw mapError(e)
        }
        try {
            while (true) {
                val raw = withContext(Dispatchers.IO) { reader.next() } ?: throw FsException.NotFound(path)
                if (safePath(raw.name) == path && raw.type != EntryType.DIRECTORY) break
            }
            // Entries with unknown size may produce at most what the ratio limit allows.
            val cap = if (declared > 0) declared else (source.size * limits.maxRatio).toLong().coerceAtLeast(1L shl 20)
            val stream = LimitedStream(reader.data(), cap, declared > 0) {
                runCatching { reader.close() }
                runCatching { source.close() }
            }
            if (offset > 0) withContext(Dispatchers.IO) { stream.skipFully(offset) }
            return stream
        } catch (e: Exception) {
            runCatching { reader.close() }
            runCatching { source.close() }
            throw if (e is FsException) e else mapError(e)
        }
    }

    private inner class LimitedStream(
        input: InputStream,
        private val cap: Long,
        private val declared: Boolean,
        private val onClose: () -> Unit,
    ) : FilterInputStream(input) {
        private var count = 0L
        private var closed = false

        private fun account(n: Int): Int {
            if (n > 0) {
                count += n
                if (count > cap) {
                    throw if (declared) FsException.Corrupt("Entry is larger than declared") else FsException.ArchiveBomb(count, count.toDouble() / compressedSize.coerceAtLeast(1))
                }
            }
            return n
        }

        override fun read(): Int {
            val b = guard { super.read() }
            if (b >= 0) account(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int = account(guard { super.read(b, off, len) })

        override fun skip(n: Long): Long {
            // Skipping must also be counted, so read and discard.
            val buf = ByteArray(minOf(n, 64 * 1024L).toInt().coerceAtLeast(1))
            var left = n
            while (left > 0) {
                val r = read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (r < 0) break
                left -= r
            }
            return n - left
        }

        fun skipFully(n: Long) {
            if (skip(n) < n) throw FsException.Corrupt("Offset beyond end of entry")
        }

        private inline fun <T> guard(block: () -> T): T = try {
            block()
        } catch (e: FsException) {
            throw e
        } catch (e: Exception) {
            throw mapError(e)
        }

        override fun markSupported() = false

        override fun close() {
            if (closed) return
            closed = true
            runCatching { super.close() }
            onClose()
        }
    }

    // --- read-only --------------------------------------------------------------------------

    private fun readOnly(path: String): Nothing = throw FsException.ReadOnly(path)
    override suspend fun openWrite(path: String, mode: WriteMode): OutputStream = readOnly(path)
    override suspend fun createDirectory(path: String) = readOnly(path)
    override suspend fun delete(path: String) = readOnly(path)
    override suspend fun rename(from: String, to: String, replace: Boolean) = readOnly(from)
}
