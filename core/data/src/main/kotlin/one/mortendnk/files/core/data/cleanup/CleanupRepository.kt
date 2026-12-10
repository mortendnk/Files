/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.cleanup

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.Size
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import one.mortendnk.files.core.database.PhotoHashDao
import one.mortendnk.files.core.database.PhotoHashEntity
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsPath
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** A file found by a cleanup scan, with the MediaStore URI used to trash or delete it. */
data class CleanupFile(
    val uri: Uri,
    val path: FsPath,
    val size: Long,
    val modified: Long,
    val mime: String?,
    /** Pixels for images (0 if unknown); used to keep the best of similar photos. */
    val width: Int = 0,
    val height: Int = 0,
)

data class AppUsage(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    /** Milliseconds since epoch, 0 if never used in the recorded history. */
    val lastUsed: Long,
    val sizeBytes: Long,
)

/** Progress callback: done / total (total may be 0 when unknown). */
fun interface ScanProgress {
    fun report(done: Int, total: Int)
}

/**
 * Finds space to free. Scans read MediaStore (fast, covers all shared storage) and never delete
 * anything: the UI hands the URIs to the system trash or delete request, which asks the user.
 */
@Singleton
class CleanupRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val photoHashes: PhotoHashDao,
) {
    private val resolver get() = context.contentResolver
    private val filesUri: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private fun query(selection: String, args: Array<String>, includeHidden: Boolean, order: String? = null): List<CleanupFile> {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT,
        )
        val out = ArrayList<CleanupFile>()
        resolver.query(filesUri, projection, selection, args, order)?.use { c ->
            while (c.moveToNext()) {
                val data = c.getString(1) ?: continue
                if (!includeHidden && data.split('/').any { it.startsWith(".") }) continue
                if (EXCLUDED.containsMatchIn(data)) continue
                val path = runCatching { FsPath(FileSystemId.Local, FsPath.normalize(data)) }.getOrNull() ?: continue
                out += CleanupFile(
                    uri = ContentUris.withAppendedId(filesUri, c.getLong(0)),
                    path = path,
                    size = c.getLong(2),
                    modified = c.getLong(3) * 1000,
                    mime = c.getString(4),
                    width = c.getInt(5),
                    height = c.getInt(6),
                )
            }
        }
        return out
    }

    // Folders have MIME type null and size 0 in MediaStore; trashed and pending rows are excluded by default.
    private companion object {
        /** App-private storage is never a cleanup target. */
        val EXCLUDED = Regex("/Android/(data|obb)(/|$)")
    }

    private val fileClause = "${MediaStore.MediaColumns.MIME_TYPE} IS NOT NULL"

    suspend fun largeFiles(minBytes: Long, includeHidden: Boolean): List<CleanupFile> = withContext(Dispatchers.IO) {
        query("$fileClause AND ${MediaStore.MediaColumns.SIZE} >= ?", arrayOf(minBytes.toString()), includeHidden,
            "${MediaStore.MediaColumns.SIZE} DESC")
    }

    /**
     * Groups files with identical content. Candidates share a size, then a hash of the first
     * 64 KiB, and finally a SHA-256 of the whole file, so only real duplicates end up together.
     */
    suspend fun duplicates(minBytes: Long, includeHidden: Boolean, progress: ScanProgress): List<List<CleanupFile>> = withContext(Dispatchers.IO) {
        val bySize = query("$fileClause AND ${MediaStore.MediaColumns.SIZE} >= ?", arrayOf(minBytes.toString()), includeHidden)
            .groupBy { it.size }.values.filter { it.size > 1 }
        val total = bySize.sumOf { it.size }
        var done = 0
        val groups = ArrayList<List<CleanupFile>>()
        for (sameSize in bySize) {
            val byHead = sameSize.groupBy { f -> hash(f.uri, limit = 64 * 1024).also { done++; progress.report(done, total) } }
                .filterKeys { it != null }.values.filter { it.size > 1 }
            for (candidates in byHead) {
                currentCoroutineContext().ensureActive()
                val full = if (candidates.first().size <= 64 * 1024) listOf(candidates)
                else candidates.groupBy { hash(it.uri, limit = Long.MAX_VALUE) }.filterKeys { it != null }.values.filter { it.size > 1 }
                groups += full.map { g -> g.sortedBy { it.modified } }
            }
        }
        groups.sortedByDescending { g -> g.first().size * (g.size - 1) }
    }

    private suspend fun hash(uri: Uri, limit: Long): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        resolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(256 * 1024)
            var left = limit
            while (left > 0) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                digest.update(buf, 0, n)
                left -= n
            }
        } ?: return@runCatching null
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** Groups visually similar photos (dHash within [maxDistance] bits); hashes are cached in Room. */
    suspend fun similarPhotos(maxDistance: Int, includeHidden: Boolean, progress: ScanProgress): List<List<CleanupFile>> = withContext(Dispatchers.IO) {
        val images = query("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?", arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString()), includeHidden)
        val ids = images.map { ContentUris.parseId(it.uri) }
        val cached = ids.chunked(900).flatMap { photoHashes.get(it) }.associateBy { it.mediaId }
        val hashes = HashMap<Long, Long>()
        val fresh = ArrayList<PhotoHashEntity>()
        images.forEachIndexed { i, f ->
            currentCoroutineContext().ensureActive()
            val id = ids[i]
            val c = cached[id]
            if (c != null && c.dateModified == f.modified) {
                hashes[id] = c.dHash
            } else {
                dHash(f.uri)?.let { h ->
                    hashes[id] = h
                    fresh += PhotoHashEntity(id, f.modified, h, 0, 0)
                }
            }
            if (fresh.size >= 200) { photoHashes.save(fresh.toList()); fresh.clear() }
            progress.report(i + 1, images.size)
        }
        if (fresh.isNotEmpty()) photoHashes.save(fresh)
        if (ids.size < 900) photoHashes.retainOnly(ids)
        val hashed = images.filter { ContentUris.parseId(it.uri) in hashes }
        DHash.cluster(hashed, { hashes.getValue(ContentUris.parseId(it.uri)) }, maxDistance)
            // Highest resolution first: that one is kept by default.
            .map { g -> g.sortedWith(compareByDescending<CleanupFile> { it.width.toLong() * it.height }.thenByDescending { it.size }) }
            .sortedByDescending { g -> g.drop(1).sumOf { it.size } }
    }

    private fun dHash(uri: Uri): Long? = runCatching {
        // The system thumbnail is small and already decoded/cached by MediaStore.
        val thumb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.loadThumbnail(uri, Size(96, 96), null)
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Thumbnails.getThumbnail(resolver, ContentUris.parseId(uri), MediaStore.Images.Thumbnails.MICRO_KIND, null)
                ?: return@runCatching null
        }
        val small = Bitmap.createScaledBitmap(thumb, 9, 8, true)
        val px = IntArray(72)
        small.getPixels(px, 0, 9, 0, 0, 9, 8)
        if (small !== thumb) small.recycle()
        thumb.recycle()
        DHash.of(DHash.luminance(px))
    }.getOrNull()

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** User-installed apps not opened for [days] days (needs usage access), largest first. */
    suspend fun unusedApps(days: Int): List<AppUsage> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val usage = context.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val stats = usage.queryAndAggregateUsageStats(now - TimeUnit.DAYS.toMillis(730), now)
        val storageStats = context.getSystemService(StorageStatsManager::class.java)
        val cutoff = now - TimeUnit.DAYS.toMillis(days.toLong())
        pm.getInstalledApplications(0)
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && it.packageName != context.packageName }
            .mapNotNull { info ->
                val last = stats[info.packageName]?.lastTimeUsed ?: 0L
                val installed = runCatching { pm.getPackageInfo(info.packageName, 0).firstInstallTime }.getOrDefault(0L)
                if (maxOf(last, installed) > cutoff) return@mapNotNull null
                val size = runCatching {
                    val s = storageStats.queryStatsForPackage(StorageManager.UUID_DEFAULT, info.packageName, Process.myUserHandle())
                    s.appBytes + s.dataBytes + s.cacheBytes
                }.getOrDefault(0L)
                AppUsage(info.packageName, pm.getApplicationLabel(info).toString(), runCatching { pm.getApplicationIcon(info) }.getOrNull(), last, size)
            }
            .sortedByDescending { it.sizeBytes }
    }

}
