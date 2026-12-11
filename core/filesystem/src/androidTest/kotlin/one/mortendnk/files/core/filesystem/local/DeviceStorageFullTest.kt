/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.local

import android.os.StatFs
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.filesystem.ConflictChoice
import one.mortendnk.files.core.filesystem.ConflictDecision
import one.mortendnk.files.core.filesystem.ConflictResolver
import one.mortendnk.files.core.filesystem.FileOperations
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.random.Random

/**
 * A really full volume on a device: the free space is taken by a preallocated file (fast, and
 * removed again afterwards), then a copy and an atomic save run into ENOSPC. Expected: a clear
 * NoSpace error, no temporary or half-written file, and the old content kept.
 */
@RunWith(AndroidJUnit4::class)
class DeviceStorageFullTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.filesDir, "full-${System.nanoTime()}")
    private val filler = File(context.filesDir, "filler-${System.nanoTime()}.bin")
    private val fs = LocalFileSystem()
    private val ops = FileOperations { fs }

    private fun p(file: File) = FsPath(FileSystemId.Local, file.path)

    @Before
    fun setUp() {
        dir.mkdirs()
        File(dir, "source.bin").writeBytes(Random.nextBytes(8 * 1024 * 1024))
        File(dir, "target").mkdirs()
        File(dir, "note.txt").writeText("keep me")
        // Leave less than a megabyte free.
        val free = StatFs(context.filesDir.path).availableBytes
        FileOutputStream(filler).use { out -> Os.posix_fallocate(out.fd, 0, free - 512 * 1024) }
        assertThat(StatFs(context.filesDir.path).availableBytes).isLessThan(4L * 1024 * 1024)
    }

    @After
    fun tearDown() {
        filler.delete()
        dir.deleteRecursively()
    }

    private fun leftovers(folder: File) = folder.list()!!.filter { it.startsWith(FileOperations.TEMP_PREFIX) }

    @Test
    fun copyIntoFullVolumeFailsCleanly() = runBlocking {
        val result = ops.copy(listOf(p(File(dir, "source.bin"))), p(File(dir, "target")), ConflictResolver { _, _ -> ConflictDecision(ConflictChoice.OVERWRITE) })

        assertThat(result.failures.single().second).isInstanceOf(FsException.NoSpace::class.java)
        assertThat(File(dir, "target").list()!!.toList()).isEmpty()
    }

    @Test
    fun saveOnFullVolumeKeepsOldContent() = runBlocking {
        val error = runCatching { ops.writeAtomically(p(File(dir, "note.txt")), ByteArray(4 * 1024 * 1024)) }.exceptionOrNull()

        assertThat(error).isInstanceOf(FsException.NoSpace::class.java)
        assertThat(File(dir, "note.txt").readText()).isEqualTo("keep me")
        assertThat(leftovers(dir)).isEmpty()
    }
}
