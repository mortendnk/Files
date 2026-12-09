/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.thumbnails

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import okio.buffer
import okio.source
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.filesystem.FileCategory
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FileTypes
import one.mortendnk.files.core.filesystem.FsPath
import java.io.File
import java.util.zip.ZipFile

/**
 * Coil model for a file thumbnail. [lastModified] and [size] are part of the cache key so a changed
 * file gets a new thumbnail.
 */
data class Thumbnail(val path: FsPath, val lastModified: Long, val size: Long)

class ThumbnailKeyer : Keyer<Thumbnail> {
    override fun key(data: Thumbnail, options: Options): String =
        "${data.path.serialize()}@${data.lastModified}:${data.size}"
}

/**
 * Produces thumbnails for images, videos, audio covers, PDFs (first page), APK icons and EPUB
 * covers. Decoders run on untrusted files, so every path is wrapped: a broken file yields no
 * thumbnail (the UI falls back to the type icon) instead of a crash. Bitmaps are always
 * subsampled by Coil to the requested size.
 */
class ThumbnailFetcher(
    private val data: Thumbnail,
    private val options: Options,
    private val context: Context,
    private val registry: FileSystemRegistry,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val category = FileTypes.fromName(data.path.name).category
        val local = data.path.fs == FileSystemId.Local
        return when (category) {
            FileCategory.IMAGE -> source()
            FileCategory.RAW_IMAGE -> if (local) exifThumbnail(File(data.path.path)) else null
            FileCategory.VIDEO -> if (local) frame(File(data.path.path)) else null
            FileCategory.AUDIO -> if (local) audioCover(File(data.path.path)) else null
            FileCategory.PDF -> if (local) pdfPage(File(data.path.path)) else null
            FileCategory.APK -> if (local && data.path.name.endsWith(".apk", true)) apkIcon(File(data.path.path)) else null
            FileCategory.EBOOK -> if (local) epubCover(File(data.path.path)) else null
            else -> null
        }
    }

    private suspend fun source(): FetchResult {
        // Limit remote thumbnails to reasonably small files so browsing a NAS does not download
        // gigabytes; local files are read directly.
        if (data.path.fs != FileSystemId.Local && data.size > REMOTE_LIMIT) error("too large for remote thumbnail")
        val stream = registry.get(data.path.fs).openRead(data.path.path)
        return SourceFetchResult(
            source = ImageSource(stream.source().buffer(), options.fileSystem),
            mimeType = FileTypes.fromName(data.path.name).mimeType,
            dataSource = DataSource.DISK,
        )
    }

    private fun bitmapResult(bitmap: Bitmap?): FetchResult? = bitmap?.let {
        ImageFetchResult(image = it.asImage(), isSampled = true, dataSource = DataSource.DISK)
    }

    private fun targetPx(): Int = 512

    private fun frame(file: File): FetchResult? = MediaMetadataRetriever().useRetriever(file) { r ->
        val px = targetPx()
        val scaled = if (android.os.Build.VERSION.SDK_INT >= 27) {
            r.getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px)
        } else {
            null
        }
        scaled ?: r.frameAtTime
    }.let(::bitmapResult)

    private fun audioCover(file: File): FetchResult? = MediaMetadataRetriever().useRetriever(file) { r ->
        r.embeddedPicture?.let { bytes -> decodeSampled(bytes) }
    }.let(::bitmapResult)

    private fun exifThumbnail(file: File): FetchResult? = runCatching {
        androidx.exifinterface.media.ExifInterface(file).thumbnailBitmap
    }.getOrNull().let(::bitmapResult)

    private fun pdfPage(file: File): FetchResult? = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount == 0) return@use null
                renderer.openPage(0).use { page ->
                    val scale = targetPx().toFloat() / maxOf(page.width, page.height)
                    val bmp = createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1))
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    }.getOrNull().let(::bitmapResult)

    private fun apkIcon(file: File): FetchResult? = runCatching {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(file.path, PackageManager.GET_META_DATA) ?: return@runCatching null
        val app = info.applicationInfo ?: return@runCatching null
        app.sourceDir = file.path
        app.publicSourceDir = file.path
        app.loadIcon(pm).toBitmap(targetPx() / 3, targetPx() / 3)
    }.getOrNull().let(::bitmapResult)

    private fun epubCover(file: File): FetchResult? = runCatching {
        ZipFile(file).use { zip ->
            val entry = zip.entries().asSequence()
                .filter { !it.isDirectory && it.size in 1..MAX_COVER_BYTES }
                .filter { e -> e.name.substringAfterLast('/').lowercase().let { n -> "cover" in n && (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png")) } }
                .firstOrNull() ?: return@use null
            zip.getInputStream(entry).use { decodeSampled(it.readBytes()) }
        }
    }.getOrNull().let(::bitmapResult)

    private fun decodeSampled(bytes: ByteArray): Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetPx()) sample *= 2
        return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private inline fun <T> MediaMetadataRetriever.useRetriever(file: File, block: (MediaMetadataRetriever) -> T?): T? =
        try {
            setDataSource(file.path)
            block(this)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { release() }
        }

    class Factory(private val context: Context, private val registry: FileSystemRegistry) : Fetcher.Factory<Thumbnail> {
        override fun create(data: Thumbnail, options: Options, imageLoader: ImageLoader): Fetcher =
            ThumbnailFetcher(data, options, context, registry)
    }

    companion object {
        private const val REMOTE_LIMIT = 20L * 1024 * 1024
        private const val MAX_COVER_BYTES = 10L * 1024 * 1024
    }
}
