/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Based on ReadArchive.kt of Material Files (Copyright (c) 2023 Hai Zhang). Fixes the data stream,
 * which ignored the offset of read(b, off, len) (ByteBuffer.wrap followed by clear()) and could write
 * past the requested length.
 */

package one.mortendnk.files.core.filesystem.archive

import android.system.OsConstants
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.SeekableSource
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.charset.Charset

/** libarchive (zip, 7z, rar, tar and compressed variants, iso, cpio, ...) via JNI. Android only. */
object LibArchiveBackend : ArchiveBackend {
    override fun open(source: SeekableSource, passwords: List<String>, charset: Charset): ArchiveReader =
        LibArchiveReader(source, passwords, charset)
}

private class LibArchiveReader(
    private val source: SeekableSource,
    passwords: List<String>,
    private val charset: Charset,
) : ArchiveReader {

    private val archive = Archive.readNew()
    private val buffer: ByteBuffer = ByteBuffer.allocateDirect(64 * 1024)
    private val heap = ByteArray(64 * 1024)
    private var position = 0L
    private var stream: InputStream? = null

    private fun streamAt(pos: Long): InputStream {
        stream?.takeIf { position == pos }?.let { return it }
        runCatching { stream?.close() }
        position = pos
        return source.openAt(pos).also { stream = it }
    }

    init {
        var ok = false
        try {
            Archive.setCharset(archive, Charsets.UTF_8.name().toByteArray())
            Archive.readSupportFilterAll(archive)
            Archive.readSupportFormatAll(archive)
            Archive.readSetCallbackData(archive, null)
            Archive.readSetReadCallback<Any?>(archive) { _, _ ->
                val n = io("read") { streamAt(position).read(heap) }
                if (n <= 0) {
                    null
                } else {
                    position += n
                    buffer.clear()
                    buffer.put(heap, 0, n)
                    buffer.flip()
                    buffer
                }
            }
            Archive.readSetSkipCallback<Any?>(archive) { _, _, request ->
                val target = (position + request).coerceAtMost(source.size)
                val skipped = target - position
                runCatching { stream?.close() }
                stream = null
                position = target
                skipped
            }
            Archive.readSetSeekCallback<Any?>(archive) { _, _, offset, whence ->
                val target = when (whence) {
                    OsConstants.SEEK_SET -> offset
                    OsConstants.SEEK_CUR -> position + offset
                    OsConstants.SEEK_END -> source.size + offset
                    else -> throw ArchiveException(Archive.ERRNO_FATAL, "Unknown whence $whence")
                }
                if (target < 0) throw ArchiveException(Archive.ERRNO_FATAL, "Negative seek")
                if (target != position) {
                    runCatching { stream?.close() }
                    stream = null
                    position = target
                }
                target
            }
            for (p in passwords) Archive.readAddPassphrase(archive, p.toByteArray())
            Archive.readOpen1(archive)
            ok = true
        } finally {
            if (!ok) close()
        }
    }

    private inline fun <T> io(what: String, block: () -> T): T = try {
        block()
    } catch (e: InterruptedIOException) {
        throw ArchiveException(OsConstants.EINTR, what, e)
    } catch (e: IOException) {
        throw ArchiveException(Archive.ERRNO_FATAL, what, e)
    }

    override fun next(): RawArchiveEntry? {
        val entry = Archive.readNextHeader(archive)
        if (entry == 0L) return null
        val name = ArchiveEntry.pathnameUtf8(entry) ?: ArchiveEntry.pathname(entry)?.toString(charset)
            ?: throw ArchiveException(Archive.ERRNO_FATAL, "Entry without name")
        val stat = ArchiveEntry.stat(entry)
        val type = when (stat.stMode and ArchiveEntry.AE_IFMT) {
            ArchiveEntry.AE_IFDIR -> EntryType.DIRECTORY
            ArchiveEntry.AE_IFREG -> EntryType.FILE
            ArchiveEntry.AE_IFLNK -> EntryType.SYMLINK
            else -> EntryType.OTHER
        }
        return RawArchiveEntry(
            name = name,
            type = type,
            size = if (ArchiveEntry.sizeIsSet(entry)) stat.stSize else -1,
            lastModified = if (ArchiveEntry.mtimeIsSet(entry)) stat.stMtim.tvSec * 1000 + stat.stMtim.tvNsec / 1_000_000 else 0,
            mode = stat.stMode and 0xFFF,
            symlinkTarget = ArchiveEntry.symlinkUtf8(entry) ?: ArchiveEntry.symlink(entry)?.toString(charset),
            encrypted = ArchiveEntry.isEncrypted(entry),
        )
    }

    private val dataBuffer: ByteBuffer = ByteBuffer.allocateDirect(64 * 1024)

    override fun data(): InputStream = object : InputStream() {
        private val one = ByteArray(1)
        override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            // Read into our own direct buffer and copy exactly len bytes to b[off]; the JNI layer is not
            // relied upon to honour array offsets of heap buffers.
            dataBuffer.clear()
            dataBuffer.limit(minOf(len, dataBuffer.capacity()))
            Archive.readData(archive, dataBuffer)
            dataBuffer.flip()
            val n = dataBuffer.remaining()
            if (n == 0) return -1
            dataBuffer.get(b, off, n)
            return n
        }
    }

    override fun close() {
        runCatching { Archive.readFree(archive) }
        runCatching { stream?.close() }
    }
}
