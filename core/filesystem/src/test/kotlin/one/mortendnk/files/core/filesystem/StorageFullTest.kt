/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.testing.InMemoryFileSystem
import org.junit.Test

/** A full target volume: clear error, no half-written file, existing files untouched. */
class StorageFullTest {
    private val fs = InMemoryFileSystem(capacity = 1024 * 1024)
    private val ops = FileOperations { fs }
    private fun p(path: String) = FsPath(fs.id, path)

    @Test
    fun copyThatDoesNotFitFailsCleanly() = runBlocking {
        fs.createDirectory("/src")
        fs.createDirectory("/dst")
        fs.openWrite("/src/big.bin", WriteMode.CREATE_NEW).use { it.write(ByteArray(600 * 1024)) }
        fs.openWrite("/dst/big.bin", WriteMode.CREATE_NEW).use { it.write("old".toByteArray()) }

        val result = ops.copy(listOf(p("/src/big.bin")), p("/dst"), ConflictResolver { _, _ -> ConflictDecision(ConflictChoice.OVERWRITE) })

        assertThat(result.failures.map { it.second }.single()).isInstanceOf(FsException.NoSpace::class.java)
        val names = fs.list("/dst").map { it.name }
        assertThat(names.filter { it.startsWith(FileOperations.TEMP_PREFIX) }).isEmpty()
        // The file that was going to be replaced is still the old one.
        assertThat(fs.openRead("/dst/big.bin").use { it.readBytes() }).isEqualTo("old".toByteArray())
    }

    @Test
    fun atomicWriteThatDoesNotFitKeepsOldContent() = runBlocking {
        fs.openWrite("/fill.bin", WriteMode.CREATE_NEW).use { it.write(ByteArray(900 * 1024)) }
        fs.openWrite("/note.txt", WriteMode.CREATE_NEW).use { it.write("keep me".toByteArray()) }

        val error = runCatching { ops.writeAtomically(p("/note.txt"), ByteArray(200 * 1024)) }.exceptionOrNull()

        assertThat(error).isInstanceOf(FsException.NoSpace::class.java)
        assertThat(fs.openRead("/note.txt").use { it.readBytes() }).isEqualTo("keep me".toByteArray())
        assertThat(fs.list("/").map { it.name }.filter { it.startsWith(FileOperations.TEMP_PREFIX) }).isEmpty()
    }
}
