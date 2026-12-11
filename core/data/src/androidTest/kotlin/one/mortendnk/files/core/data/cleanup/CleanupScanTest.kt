/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.cleanup

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaScannerConnection
import android.os.Environment
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.database.FilesDatabase
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Runs the three clean-up scans over prepared files in shared storage, through MediaStore as the
 * app does: one large file, an exact duplicate pair (next to a same-sized file with other content
 * and a copy in a hidden folder), and two versions of one photo next to a different photo.
 * Only files under the test folder are looked at; the device may hold other files.
 */
@RunWith(AndroidJUnit4::class)
class CleanupScanTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private lateinit var db: FilesDatabase
    private lateinit var repo: CleanupRepository
    private lateinit var folder: File

    private fun shell(cmd: String) {
        instrumentation.uiAutomation.executeShellCommand(cmd).use { pfd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).readBytes()
        }
    }

    @Before
    fun setUp() {
        shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
        db = Room.inMemoryDatabaseBuilder(context, FilesDatabase::class.java).build()
        repo = CleanupRepository(context, db.photoHashes())
        folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "files-cleanup-test-${System.nanoTime()}")
        assertThat(folder.mkdirs()).isTrue()

        val random = Random(42)
        File(folder, "big.bin").writeBytes(random.nextBytes(12_000_000))
        val dup = random.nextBytes(200_000)
        File(folder, "copy-1.bin").writeBytes(dup)
        File(folder, "copy-2.bin").writeBytes(dup)
        File(folder, "same-size-other.bin").writeBytes(random.nextBytes(200_000))
        File(folder, ".hidden").mkdirs()
        File(folder, ".hidden/copy-3.bin").writeBytes(dup)

        val scene = scene(800, 600, flipped = false)
        save(scene, "photo.jpg", 95)
        save(Bitmap.createScaledBitmap(scene, 400, 300, true), "photo-small.jpg", 70)
        save(scene(800, 600, flipped = true), "other.jpg", 95)

        val files = folder.walk().filter { it.isFile }.map { it.path }.toList()
        val latch = CountDownLatch(files.size)
        MediaScannerConnection.scanFile(context, files.toTypedArray(), null) { _, _ -> latch.countDown() }
        assertThat(latch.await(60, TimeUnit.SECONDS)).isTrue()
    }

    @After
    fun tearDown() {
        if (::folder.isInitialized) {
            val files = folder.walk().map { it.path }.toList()
            folder.deleteRecursively()
            MediaScannerConnection.scanFile(context, files.toTypedArray(), null, null)
        }
        if (::db.isInitialized) db.close()
    }

    private fun scene(w: Int, h: Int, flipped: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val (top, bottom) = if (flipped) Color.rgb(20, 40, 30) to Color.rgb(240, 230, 200) else Color.rgb(135, 190, 235) to Color.rgb(60, 120, 50)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), top, bottom, Shader.TileMode.CLAMP) })
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (flipped) {
            // A different motif: vertical stripes of changing brightness.
            for (i in 0 until 12) {
                p.color = Color.rgb((i * 53) % 256, (i * 97) % 256, (i * 31) % 256)
                canvas.drawRect(w * i / 12f, 0f, w * (i + 1) / 12f, h.toFloat(), p)
            }
        } else {
            p.color = Color.rgb(250, 210, 60); canvas.drawCircle(w * 0.8f, h * 0.2f, h * 0.1f, p)
            p.color = Color.rgb(170, 80, 60); canvas.drawRect(w * 0.15f, h * 0.4f, w * 0.45f, h * 0.75f, p)
        }
        return bmp
    }

    private fun save(bmp: Bitmap, name: String, quality: Int) {
        File(folder, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }
    }

    private fun Iterable<CleanupFile>.namesInFolder() =
        filter { it.path.path.startsWith(folder.path + "/") }.map { it.path.path.removePrefix(folder.path + "/") }

    @Test
    fun largeFiles(): Unit = runBlocking {
        assertThat(repo.largeFiles(10_000_000, includeHidden = false).namesInFolder()).containsExactly("big.bin")
    }

    @Test
    fun exactDuplicatesOnly(): Unit = runBlocking {
        val groups = repo.duplicates(100_000, includeHidden = false) { _, _ -> }
            .map { it.namesInFolder().sorted() }.filter { it.isNotEmpty() }
        // The same-sized file with other content and the copy in the hidden folder are not included.
        assertThat(groups).containsExactly(listOf("copy-1.bin", "copy-2.bin"))
    }

    @Test
    fun hiddenFoldersOnlyWhenAsked(): Unit = runBlocking {
        val groups = repo.duplicates(100_000, includeHidden = true) { _, _ -> }
            .map { it.namesInFolder().sorted() }.filter { it.isNotEmpty() }
        assertThat(groups).containsExactly(listOf(".hidden/copy-3.bin", "copy-1.bin", "copy-2.bin"))
    }

    @Test
    fun similarPhotosAreGroupedAndTheLargestComesFirst(): Unit = runBlocking {
        val groups = repo.similarPhotos(maxDistance = 8, includeHidden = false) { _, _ -> }
            .map { it.namesInFolder() }.filter { it.isNotEmpty() }
        assertThat(groups).hasSize(1)
        // Highest resolution first: that one is kept by default.
        assertThat(groups.single()).containsExactly("photo.jpg", "photo-small.jpg").inOrder()
    }
}
