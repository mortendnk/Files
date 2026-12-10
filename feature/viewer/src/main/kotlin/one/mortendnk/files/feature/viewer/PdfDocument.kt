/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.security.MessageDigest

/**
 * PdfRenderer needs a seekable file descriptor. Local files are opened directly; anything else is
 * copied once into the app's cache (deleted when the viewer closes).
 */
class PdfDocument private constructor(private val renderer: PdfRenderer, private val fd: ParcelFileDescriptor, private val tempFile: File?) : Closeable {
    private val lock = Mutex()
    val pageCount: Int get() = renderer.pageCount

    /** Page width / height. */
    suspend fun aspect(index: Int): Float = lock.withLock {
        withContext(Dispatchers.IO) { renderer.openPage(index).use { it.width.toFloat() / it.height } }
    }

    suspend fun render(index: Int, widthPx: Int): Bitmap = lock.withLock {
        withContext(Dispatchers.IO) {
            renderer.openPage(index).use { page ->
                val w = widthPx.coerceIn(1, 4096)
                val h = (w.toLong() * page.height / page.width).toInt().coerceIn(1, 8192)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }
    }

    override fun close() {
        runCatching { renderer.close() }
        runCatching { fd.close() }
        tempFile?.delete()
    }

    companion object {
        private const val MAX_COPY = 512L * 1024 * 1024

        suspend fun open(context: Context, source: ViewerSource): PdfDocument = withContext(Dispatchers.IO) {
            val local = source.localFile
            var temp: File? = null
            val file = local ?: run {
                if (source.size > MAX_COPY) throw IllegalStateException("PDF too large to open remotely")
                val dir = File(context.cacheDir, "viewer").apply { mkdirs() }
                val name = MessageDigest.getInstance("SHA-256").digest(source.name.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
                File.createTempFile("pdf-$name", ".pdf", dir).also { f ->
                    temp = f
                    source.open().use { input -> f.outputStream().use { input.copyTo(it) } }
                }
            }
            try {
                val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                PdfDocument(PdfRenderer(fd), fd, temp)
            } catch (e: Exception) {
                temp?.delete()
                throw e
            }
        }
    }
}
