/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.testing

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import one.mortendnk.files.core.filesystem.ConflictChoice
import one.mortendnk.files.core.filesystem.ConflictDecision
import one.mortendnk.files.core.filesystem.ConflictResolver
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileOperations
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.WriteMode
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Behaviour every provider has to show. A provider test extends this class and supplies a file
 * system plus an empty, writable directory inside it. Tests that need a capability the provider
 * does not have are skipped via `assume`.
 */
abstract class FileSystemContractTest {

    /** Creates (or connects) the file system under test. */
    protected abstract fun createFileSystem(): FileSystem

    /** Absolute path of an existing, empty, writable directory for this test run. */
    protected abstract fun createTestDirectory(fs: FileSystem): String

    /** Removes what [createTestDirectory] created. */
    protected open fun cleanUp(fs: FileSystem, dir: String) {
        runBlocking { runCatching { FileOperations { fs }.deletePermanently(listOf(FsPath(fs.id, dir))) } }
    }

    /** Large file test (> 2 GiB) is expensive; enable with FILES_TEST_LARGE=1. */
    protected open val supportsLargeFiles: Boolean = true

    /** Whether names that differ only in Unicode normalization are distinct (false on SMB/macOS). */
    protected open val distinguishesUnicodeNormalization: Boolean = true

    /** False when the server stores files on a file system that forbids `"<>:|?*` (Windows/SMB). */
    protected open val allowsWindowsReservedCharacters: Boolean = true

    protected lateinit var fs: FileSystem
    protected lateinit var dir: FsPath
    protected lateinit var ops: FileOperations

    @Before
    fun setUpContract() {
        fs = createFileSystem()
        dir = FsPath(fs.id, createTestDirectory(fs))
        ops = FileOperations { fs }
    }

    @After
    fun tearDownContract() {
        if (!::fs.isInitialized) return // Skipped by an assumption in setUp.
        if (::dir.isInitialized) cleanUp(fs, dir.path)
        fs.close()
    }

    protected fun test(block: suspend () -> Unit) = runBlocking { withTimeout(120_000) { block() } }

    protected suspend fun write(path: FsPath, bytes: ByteArray, mode: WriteMode = WriteMode.CREATE_NEW) {
        fs.openWrite(path.path, mode).use { it.write(bytes) }
    }

    protected suspend fun read(path: FsPath, offset: Long = 0): ByteArray =
        fs.openRead(path.path, offset).use { it.readBytes() }

    private val overwriteAll = ConflictResolver { _, _ -> ConflictDecision(ConflictChoice.OVERWRITE) }

    // --- listing and attributes -------------------------------------------------------------

    @Test
    fun emptyDirectoryListsNothing() = test {
        assertThat(fs.list(dir.path)).isEmpty()
        assertThat(fs.stat(dir.path).type).isEqualTo(EntryType.DIRECTORY)
    }

    @Test
    fun listShowsFilesAndDirectoriesWithAttributes() = test {
        val file = dir.child("a.txt")
        write(file, "hello".toByteArray())
        fs.createDirectory(dir.child("sub").path)
        val entries = fs.list(dir.path).associateBy { it.name }
        assertThat(entries.keys).containsExactly("a.txt", "sub")
        assertThat(entries.getValue("a.txt").type).isEqualTo(EntryType.FILE)
        assertThat(entries.getValue("a.txt").size).isEqualTo(5)
        assertThat(entries.getValue("a.txt").path).isEqualTo(file)
        assertThat(entries.getValue("sub").isDirectory).isTrue()
        val stat = fs.stat(file.path)
        assertThat(stat.size).isEqualTo(5)
        // Allow for coarse server clocks / timestamp granularity, but the value must be sane.
        assertThat(stat.lastModified).isGreaterThan(System.currentTimeMillis() - 24 * 3600_000L)
    }

    @Test
    fun statOfMissingPathThrowsNotFound() = test {
        assertThrows<FsException.NotFound> { fs.stat(dir.child("missing").path) }
        assertThat(fs.exists(dir.child("missing").path)).isFalse()
    }

    @Test
    fun listingAFileIsAnError() = test {
        val file = dir.child("f")
        write(file, byteArrayOf(1))
        assertThrows<FsException> { fs.list(file.path) }
    }

    // --- reading and writing ------------------------------------------------------------------

    @Test
    fun writeThenReadRoundTrips() = test {
        val data = Random(1).nextBytes(300_000)
        val file = dir.child("data.bin")
        write(file, data)
        assertThat(read(file)).isEqualTo(data)
    }

    @Test
    fun readFromOffset() = test {
        val data = Random(2).nextBytes(10_000)
        val file = dir.child("offset.bin")
        write(file, data)
        assertThat(read(file, 7_000)).isEqualTo(data.copyOfRange(7_000, 10_000))
    }

    @Test
    fun createNewFailsIfFileExists() = test {
        val file = dir.child("x")
        write(file, byteArrayOf(1))
        assertThrows<FsException.AlreadyExists> { fs.openWrite(file.path, WriteMode.CREATE_NEW).close() }
    }

    @Test
    fun overwriteTruncates() = test {
        val file = dir.child("t")
        write(file, ByteArray(100) { 1 })
        write(file, byteArrayOf(9, 9), WriteMode.OVERWRITE)
        assertThat(read(file)).isEqualTo(byteArrayOf(9, 9))
    }

    @Test
    fun appendAddsToEnd() = test {
        assumeTrue("provider cannot append", fs.capabilities.append)
        val file = dir.child("log.txt")
        write(file, "a".toByteArray())
        write(file, "b".toByteArray(), WriteMode.APPEND)
        assertThat(String(read(file))).isEqualTo("ab")
    }

    @Test
    fun emptyFile() = test {
        val file = dir.child("empty")
        write(file, ByteArray(0))
        assertThat(fs.stat(file.path).size).isEqualTo(0)
        assertThat(read(file)).isEmpty()
    }

    // --- directories, rename, delete ----------------------------------------------------------

    @Test
    fun createDirectoryTwiceFails() = test {
        val sub = dir.child("d")
        fs.createDirectory(sub.path)
        assertThrows<FsException.AlreadyExists> { fs.createDirectory(sub.path) }
    }

    @Test
    fun renameFileAndDirectory() = test {
        val file = dir.child("old.txt")
        write(file, "1".toByteArray())
        val renamed = ops.rename(file, "new.txt")
        assertThat(fs.exists(file.path)).isFalse()
        assertThat(String(read(renamed))).isEqualTo("1")

        val sub = dir.child("folder")
        fs.createDirectory(sub.path)
        write(sub.child("inner"), "2".toByteArray())
        val renamedDir = ops.rename(sub, "folder2")
        assertThat(String(read(renamedDir.child("inner")))).isEqualTo("2")
    }

    @Test
    fun renameOntoExistingFailsWithoutReplace() = test {
        write(dir.child("a"), byteArrayOf(1))
        write(dir.child("b"), byteArrayOf(2))
        assertThrows<FsException.AlreadyExists> { fs.rename(dir.child("a").path, dir.child("b").path, replace = false) }
        assertThat(read(dir.child("b"))).isEqualTo(byteArrayOf(2))
    }

    @Test
    fun caseOnlyRename() = test {
        write(dir.child("readme.md"), byteArrayOf(1))
        val renamed = ops.rename(dir.child("readme.md"), "README.md")
        assertThat(fs.list(dir.path).map { it.name }).containsExactly("README.md")
        assertThat(read(renamed)).isEqualTo(byteArrayOf(1))
    }

    @Test
    fun deleteFileAndEmptyDirectory() = test {
        write(dir.child("f"), byteArrayOf(1))
        fs.createDirectory(dir.child("d").path)
        fs.delete(dir.child("f").path)
        fs.delete(dir.child("d").path)
        assertThat(fs.list(dir.path)).isEmpty()
    }

    @Test
    fun deletingNonEmptyDirectoryDirectlyFails() = test {
        fs.createDirectory(dir.child("d").path)
        write(dir.child("d").child("f"), byteArrayOf(1))
        assertThrows<FsException> { fs.delete(dir.child("d").path) }
        assertThat(fs.exists(dir.child("d").child("f").path)).isTrue()
    }

    @Test
    fun recursiveDelete() = test {
        buildTree(dir.child("tree"))
        val result = ops.deletePermanently(listOf(dir.child("tree")))
        assertThat(result.failures).isEmpty()
        assertThat(fs.list(dir.path)).isEmpty()
    }

    // --- copy and move --------------------------------------------------------------------------

    @Test
    fun copyTreePreservesContent() = test {
        buildTree(dir.child("src"))
        fs.createDirectory(dir.child("dst").path)
        val result = ops.copy(listOf(dir.child("src")), dir.child("dst"), overwriteAll)
        assertThat(result.failures).isEmpty()
        assertTree(dir.child("dst").child("src"))
        assertTree(dir.child("src"))
        assertNoPartialFiles(dir)
    }

    @Test
    fun moveTree() = test {
        buildTree(dir.child("src"))
        fs.createDirectory(dir.child("dst").path)
        val result = ops.move(listOf(dir.child("src")), dir.child("dst"), overwriteAll)
        assertThat(result.failures).isEmpty()
        assertTree(dir.child("dst").child("src"))
        assertThat(fs.exists(dir.child("src").path)).isFalse()
    }

    @Test
    fun copyIntoSameFolderCreatesNumberedCopy() = test {
        write(dir.child("doc.txt"), "x".toByteArray())
        ops.copy(listOf(dir.child("doc.txt")), dir, overwriteAll)
        assertThat(fs.list(dir.path).map { it.name }).containsExactly("doc.txt", "doc (1).txt")
    }

    @Test
    fun conflictSkipAndRename() = test {
        fs.createDirectory(dir.child("a").path)
        fs.createDirectory(dir.child("b").path)
        write(dir.child("a").child("f.txt"), "new".toByteArray())
        write(dir.child("b").child("f.txt"), "old".toByteArray())

        val skipped = ops.copy(listOf(dir.child("a").child("f.txt")), dir.child("b"),
            ConflictResolver { _, _ -> ConflictDecision(ConflictChoice.SKIP) })
        assertThat(skipped.skipped).isEqualTo(1)
        assertThat(String(read(dir.child("b").child("f.txt")))).isEqualTo("old")

        ops.copy(listOf(dir.child("a").child("f.txt")), dir.child("b"),
            ConflictResolver { _, _ -> ConflictDecision(ConflictChoice.RENAME) })
        assertThat(String(read(dir.child("b").child("f (1).txt")))).isEqualTo("new")

        ops.copy(listOf(dir.child("a").child("f.txt")), dir.child("b"), overwriteAll)
        assertThat(String(read(dir.child("b").child("f.txt")))).isEqualTo("new")
    }

    @Test
    fun copyFolderIntoItselfIsRejected() = test {
        fs.createDirectory(dir.child("a").path)
        fs.createDirectory(dir.child("a").child("b").path)
        assertThrows<FsException> { ops.copy(listOf(dir.child("a")), dir.child("a").child("b"), overwriteAll) }
    }

    @Test
    fun writeAtomicallyReplacesContentWithoutLeftovers() = test {
        val f = dir.child("edit.txt")
        ops.writeAtomically(f, "first".toByteArray())
        assertThat(String(read(f))).isEqualTo("first")
        ops.writeAtomically(f, "second, longer".toByteArray())
        assertThat(String(read(f))).isEqualTo("second, longer")
        assertThat(fs.list(dir.path).map { it.name }).containsExactly("edit.txt")
    }

    @Test
    fun cancelledCopyLeavesNoPartialFile() = test {
        val big = dir.child("big.bin")
        fs.openWrite(big.path, WriteMode.CREATE_NEW).use { out ->
            val chunk = ByteArray(1024 * 1024)
            repeat(64) { out.write(chunk) }
        }
        fs.createDirectory(dir.child("dst").path)
        val copied = AtomicLong()
        withContext(Dispatchers.Default) {
            val job = async {
                ops.copy(listOf(big), dir.child("dst"), overwriteAll) { p -> copied.set(p.doneBytes) }
            }
            while (copied.get() < 2 * 1024 * 1024 && job.isActive) Thread.sleep(5)
            job.cancel()
            val failure = runCatching { job.await() }.exceptionOrNull()
            failure?.let { assertThat(it).isInstanceOf(CancellationException::class.java) }
            // Either the copy finished before the cancel arrived (possible with server side copy) or
            // nothing of it is left: never a truncated target.
            val names = fs.list(dir.child("dst").path).map { it.name }
            if (failure == null) {
                assertThat(fs.stat(dir.child("dst").child("big.bin").path).size).isEqualTo(64L * 1024 * 1024)
            } else {
                assertThat(names).doesNotContain("big.bin")
            }
        }
        assertNoPartialFiles(dir.child("dst"))
    }

    // --- names --------------------------------------------------------------------------------

    @Test
    fun specialCharactersAndUnicode() = test {
        val names = listOf(
            "with space.txt", "umlaut-äöüß.txt", "emoji-😀.txt", "quote'and\"double.txt",
            "percent%20and#hash?.txt", "cjk-日本語.txt", "ÆØÅ æøå.txt",
        ).filter { allowsWindowsReservedCharacters || it.none { c -> c in "<>:\"|?*" } }
        for (n in names) write(dir.child(n), n.toByteArray())
        val listed = fs.list(dir.path).map { java.text.Normalizer.normalize(it.name, java.text.Normalizer.Form.NFC) }
        assertThat(listed).containsExactlyElementsIn(names)
        for (n in names) assertThat(String(read(dir.child(n)))).isEqualTo(n)
    }

    @Test
    fun longNames() = test {
        val name = "n".repeat(200) + ".txt"
        write(dir.child(name), byteArrayOf(1))
        assertThat(fs.list(dir.path).map { it.name }).containsExactly(name)
        var deep = dir
        repeat(12) { deep = deep.child("level-$it-" + "x".repeat(30)); fs.createDirectory(deep.path) }
        write(deep.child("leaf"), byteArrayOf(2))
        assertThat(read(deep.child("leaf"))).isEqualTo(byteArrayOf(2))
    }

    @Test
    fun invalidNamesAreRejectedBeforeReachingTheProvider() = test {
        for (bad in listOf("", ".", "..", "a/b", "a\u0000b")) {
            assertThrows<FsException.InvalidName> { dir.child(bad) }
        }
    }

    // --- large files --------------------------------------------------------------------------

    @Test
    fun largeFileOver2GiB() = test {
        assumeTrue("set FILES_TEST_LARGE=1", System.getenv("FILES_TEST_LARGE") == "1" && supportsLargeFiles)
        val size = 2L * 1024 * 1024 * 1024 + 4096
        val file = dir.child("large.bin")
        fs.openWrite(file.path, WriteMode.CREATE_NEW).use { out ->
            val chunk = ByteArray(8 * 1024 * 1024) { (it % 251).toByte() }
            var left = size
            while (left > 0) {
                val n = minOf(left, chunk.size.toLong()).toInt()
                out.write(chunk, 0, n)
                left -= n
            }
        }
        assertThat(fs.stat(file.path).size).isEqualTo(size)
        val tail = read(file, size - 10)
        assertThat(tail.size).isEqualTo(10)
    }

    // --- helpers ------------------------------------------------------------------------------

    protected suspend fun buildTree(root: FsPath) {
        fs.createDirectory(root.path)
        write(root.child("one.txt"), "one".toByteArray())
        fs.createDirectory(root.child("nested").path)
        write(root.child("nested").child("two.txt"), "two".toByteArray())
        fs.createDirectory(root.child("nested").child("empty").path)
    }

    protected suspend fun assertTree(root: FsPath) {
        assertThat(String(read(root.child("one.txt")))).isEqualTo("one")
        assertThat(String(read(root.child("nested").child("two.txt")))).isEqualTo("two")
        assertThat(fs.stat(root.child("nested").child("empty").path).isDirectory).isTrue()
    }

    protected suspend fun assertNoPartialFiles(root: FsPath) {
        val partial = fs.list(root.path).filter { it.name.startsWith(FileOperations.TEMP_PREFIX) }
        assertThat(partial).isEmpty()
    }

    protected inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return
            throw AssertionError("Expected ${T::class.simpleName} but got $e", e)
        }
        throw AssertionError("Expected ${T::class.simpleName} but nothing was thrown")
    }

    @Suppress("unused")
    protected fun InputStream.drain(): Long {
        var n = 0L
        val b = ByteArray(65536)
        while (true) {
            val r = read(b)
            if (r < 0) return n
            n += r
        }
    }
}
