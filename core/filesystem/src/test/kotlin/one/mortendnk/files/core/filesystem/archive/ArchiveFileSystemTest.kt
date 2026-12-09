/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.archive

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.SeekableSource
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Index, path safety and limits of [ArchiveFileSystem], driven by a java.util.zip backend (the
 * libarchive backend is JNI and covered by instrumented tests).
 */
class ArchiveFileSystemTest {

    /**
     * Reads zips with java.util.zip. Each entry is buffered so that its real size is known (like
     * libarchive reports it from the headers); [fakeSizes] simulates lying headers and -1 simulates
     * formats that do not declare sizes.
     */
    private class ZipBackend(private val fakeSizes: Map<String, Long> = emptyMap()) : ArchiveBackend {
        override fun open(source: SeekableSource, passwords: List<String>, charset: Charset): ArchiveReader {
            val zip = ZipInputStream(source.openAt(0), charset)
            var current = ByteArray(0)
            return object : ArchiveReader {
                override fun next(): RawArchiveEntry? {
                    val e: ZipEntry = zip.nextEntry ?: return null
                    current = zip.readBytes()
                    return RawArchiveEntry(
                        name = e.name,
                        type = if (e.isDirectory) EntryType.DIRECTORY else EntryType.FILE,
                        size = fakeSizes[e.name] ?: current.size.toLong(),
                        lastModified = e.time,
                    )
                }
                override fun data(): InputStream = current.inputStream()
                override fun close() = zip.close()
            }
        }
    }

    private fun zip(vararg entries: Pair<String, ByteArray?>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                data?.let { z.write(it) }
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun mount(bytes: ByteArray, backend: ArchiveBackend = ZipBackend(), limits: ArchiveLimits = ArchiveLimits()) =
        ArchiveFileSystem(
            FileSystemId.Archive(FsPath.local("/test.zip")),
            openSource = {
                object : SeekableSource {
                    override val size = bytes.size.toLong()
                    override fun openAt(offset: Long): InputStream = bytes.inputStream().also { it.skip(offset) }
                    override fun close() = Unit
                }
            },
            backend = backend,
            limits = limits,
        )

    @Test
    fun listsNestedEntriesAndImplicitDirectories() = runBlocking<Unit> {
        val fs = mount(zip("a/b/c.txt" to "hello".toByteArray(), "top.txt" to "x".toByteArray(), "empty/" to null))
        assertThat(fs.list("/").map { it.name }).containsExactly("a", "top.txt", "empty")
        assertThat(fs.list("/a").map { it.name }).containsExactly("b")
        assertThat(fs.stat("/a/b/c.txt").size).isEqualTo(5)
        assertThat(fs.openRead("/a/b/c.txt").readBytes().decodeToString()).isEqualTo("hello")
        assertThat(fs.openRead("/a/b/c.txt", offset = 2).readBytes().decodeToString()).isEqualTo("llo")
    }

    @Test
    fun zipSlipEntriesAreNeverExposed() = runBlocking<Unit> {
        val fs = mount(
            zip(
                "../evil.txt" to "x".toByteArray(),
                "a/../../evil2.txt" to "x".toByteArray(),
                "/etc/passwd" to "x".toByteArray(),
                "..\\windows.txt" to "x".toByteArray(),
                "C:/drive.txt" to "x".toByteArray(),
                "ok/./fine.txt" to "fine".toByteArray(),
            ),
        )
        assertThat(fs.list("/").map { it.name }).containsExactly("etc", "ok")
        // The absolute path is contained inside the archive root, not the device root.
        assertThat(fs.stat("/etc/passwd").type).isEqualTo(EntryType.FILE)
        assertThat(fs.list("/ok").map { it.name }).containsExactly("fine.txt")
        assertThat(fs.skippedUnsafeEntries()).isEqualTo(4)
    }

    @Test
    fun safePathRules() {
        val fs = mount(zip())
        assertThat(fs.safePath("a/b")).isEqualTo("/a/b")
        assertThat(fs.safePath("a\\b")).isEqualTo("/a/b")
        assertThat(fs.safePath("./a//b/")).isEqualTo("/a/b")
        assertThat(fs.safePath("..")).isNull()
        assertThat(fs.safePath("a/../b")).isNull()
        assertThat(fs.safePath("")).isNull()
        assertThat(fs.safePath("D:\\x")).isNull()
        assertThat(fs.safePath("a/" + "x".repeat(300))).isNull()
    }

    @Test
    fun entryLargerThanDeclaredIsCorrupt() = runBlocking<Unit> {
        val bytes = zip("data.bin" to ByteArray(10_000))
        val fs = mount(bytes, ZipBackend(fakeSizes = mapOf("data.bin" to 100L)))
        try {
            fs.openRead("/data.bin").use { it.readBytes() }
            throw AssertionError("read more than declared")
        } catch (e: FsException.Corrupt) {
            // expected
        }
    }

    @Test
    fun decompressionBombIsRefusedBeforeExtraction() = runBlocking<Unit> {
        val bytes = zip("zeros.bin" to ByteArray(20_000_000))
        val fs = mount(bytes, limits = ArchiveLimits(ratioCheckAbove = 1_000_000, maxRatio = 100.0))
        try {
            fs.list("/")
            throw AssertionError("bomb not detected")
        } catch (e: FsException.ArchiveBomb) {
            assertThat(e.uncompressedSize).isEqualTo(20_000_000L)
            assertThat(e.ratio).isGreaterThan(100.0)
        }
    }

    @Test
    fun entryWithoutDeclaredSizeStopsAtRatioLimit() = runBlocking<Unit> {
        val bytes = zip("zeros.bin" to ByteArray(5_000_000))
        val fs = mount(bytes, ZipBackend(fakeSizes = mapOf("zeros.bin" to -1L)), ArchiveLimits(maxRatio = 10.0))
        try {
            fs.openRead("/zeros.bin").use { it.readBytes() }
            throw AssertionError("unbounded entry was read completely")
        } catch (e: FsException.ArchiveBomb) {
            // expected
        }
    }

    @Test
    fun tooManyEntriesIsRefused() = runBlocking<Unit> {
        val entries = (1..50).map { "f$it" to byteArrayOf(1) }.toTypedArray()
        val fs = mount(zip(*entries), limits = ArchiveLimits(maxEntries = 10))
        try {
            fs.list("/")
            throw AssertionError("entry limit not enforced")
        } catch (e: FsException.ArchiveBomb) {
            // expected
        }
    }

    @Test
    fun legacyEncodedNamesUseChosenCharset() = runBlocking<Unit> {
        val cp437 = Charset.forName("IBM437")
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, cp437).use { z ->
            z.putNextEntry(ZipEntry("Bücher.txt")); z.write(1); z.closeEntry()
        }
        val fs = ArchiveFileSystem(
            FileSystemId.Archive(FsPath.local("/legacy.zip")),
            openSource = {
                val bytes = out.toByteArray()
                object : SeekableSource {
                    override val size = bytes.size.toLong()
                    override fun openAt(offset: Long): InputStream = bytes.inputStream().also { it.skip(offset) }
                    override fun close() = Unit
                }
            },
            backend = ZipBackend(),
            charset = cp437,
        )
        assertThat(fs.list("/").map { it.name }).containsExactly("Bücher.txt")
    }

    @Test
    fun archiveIsReadOnly() = runBlocking<Unit> {
        val fs = mount(zip("a.txt" to byteArrayOf(1)))
        try {
            fs.delete("/a.txt")
            throw AssertionError("deleted inside an archive")
        } catch (e: FsException.ReadOnly) {
            // expected
        }
    }
}
