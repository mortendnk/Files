/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.trash

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.data.storage.StorageRepository
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsPath
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/** One file in the system trash. */
data class TrashedItem(
    val uri: Uri,
    val displayName: String,
    /** Original folder, e.g. "/storage/emulated/0/Download". */
    val originalFolder: String,
    val size: Long,
    /** Milliseconds since epoch when the system deletes the item for good. */
    val expiresAt: Long,
    val mimeType: String?,
    val isImageOrVideo: Boolean,
)

/** Result of resolving local paths to MediaStore items before trashing them. */
data class TrashPreparation(
    val uris: List<Uri>,
    /** Files that could not be indexed by MediaStore and therefore cannot go to the trash. */
    val unresolved: List<FsPath>,
    /** Folders that were selected; removed afterwards if they end up empty. */
    val folders: List<FsPath>,
    val fileCount: Int,
    val totalBytes: Long,
)

/**
 * The Android system trash (MediaStore, API 30+), the same one Google Files uses. Items stay for
 * 30 days and can be restored to their original location.
 */
@Singleton
class TrashRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val registry: FileSystemRegistry,
    private val storage: StorageRepository,
) {
    @get:androidx.annotation.ChecksSdkIntAtLeast(api = Build.VERSION_CODES.R)
    val isSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** MANAGE_MEDIA lets trash/restore/delete requests complete without a system dialog. */
    val canManageMedia: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && MediaStore.canManageMedia(context)

    /**
     * With all-files access the app may set IS_TRASHED itself: works for every file type (trash
     * requests only accept images, video and audio) and needs no system dialog.
     */
    @get:androidx.annotation.ChecksSdkIntAtLeast(api = Build.VERSION_CODES.R)
    val canTrashDirectly: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()

    /** Whether [path] can go to the system trash at all (shared storage, not Android/data|obb). */
    fun canTrash(path: FsPath): Boolean =
        isSupported && path.fs == FileSystemId.Local && path.path.startsWith("/storage/") &&
            !storage.isTrashExcluded(path)

    /** Collects all files below [paths] and makes sure MediaStore knows them. */
    @RequiresApi(Build.VERSION_CODES.R)
    suspend fun prepare(paths: List<FsPath>): TrashPreparation = withContext(Dispatchers.IO) {
        val files = ArrayList<Pair<FsPath, Long>>()
        val folders = ArrayList<FsPath>()
        val fs = registry.local
        suspend fun walk(p: FsPath) {
            val e = fs.stat(p.path, followLinks = false)
            if (e.type == EntryType.DIRECTORY) {
                folders += p
                fs.list(p.path).forEach { walk(it.path) }
            } else {
                files += p to e.size
            }
        }
        paths.forEach { walk(it) }

        val uris = ArrayList<Uri>(files.size)
        val unresolved = ArrayList<FsPath>()
        val known = queryUris(files.map { it.first.path })
        val direct = canTrashDirectly
        for ((path, _) in files) {
            val uri = known[path.path] ?: scan(path.path)?.let(::mediaUriFor)
            // Without all-files access only media files can go through a trash request.
            if (uri != null && (direct || isMediaUri(uri))) uris += uri else unresolved += path
        }
        TrashPreparation(uris, unresolved, folders, files.size, files.sumOf { it.second })
    }

    /**
     * Moves [uris] into (or, with [trashed] = false, out of) the trash. Done directly when
     * possible (returns null); otherwise returns the system request to launch.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    suspend fun setTrashed(uris: List<Uri>, trashed: Boolean): IntentSender? = withContext(Dispatchers.IO) {
        val failed = if (canTrashDirectly) {
            val values = android.content.ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0) }
            uris.filter { uri -> runCatching { context.contentResolver.update(uri, values, null, null) == 0 }.getOrDefault(true) }
        } else {
            uris
        }
        failed.filter(::isMediaUri).takeIf { it.isNotEmpty() }?.let { trashRequest(it, trashed) }
    }

    /** Deletes [uris] for good (the caller has already asked). Same direct/request split as [setTrashed]. */
    @RequiresApi(Build.VERSION_CODES.R)
    suspend fun delete(uris: List<Uri>): IntentSender? = withContext(Dispatchers.IO) {
        val failed = if (canTrashDirectly) {
            uris.filter { uri -> runCatching { context.contentResolver.delete(uri, null, null) == 0 }.getOrDefault(true) }
        } else {
            uris
        }
        failed.filter(::isMediaUri).takeIf { it.isNotEmpty() }?.let { deleteRequest(it) }
    }

    /** IntentSender that moves [uris] into (or, with [trashed] = false, out of) the trash. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun trashRequest(uris: List<Uri>, trashed: Boolean): IntentSender =
        MediaStore.createTrashRequest(context.contentResolver, uris, trashed).intentSender

    /** IntentSender that deletes trashed [uris] for good. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun deleteRequest(uris: List<Uri>): IntentSender =
        MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender

    /**
     * After trashing, remove selected folders that are now really empty. Trashed files stay
     * physically in their folder (as hidden ".trashed-…" files) until they expire, so a folder
     * that still contains them is kept; deleting it would destroy the trashed files.
     */
    suspend fun removeEmptyFolders(folders: List<FsPath>) = withContext(Dispatchers.IO) {
        for (folder in folders.sortedByDescending { it.path.length }) {
            runCatching {
                if (registry.local.list(folder.path).isEmpty()) registry.local.delete(folder.path)
            }
        }
    }

    /**
     * Before restoring, recreate missing original folders (e.g. when the user removed the folder
     * after trashing), so MediaStore can move the files back to their original location.
     */
    suspend fun ensureOriginalFolders(items: List<TrashedItem>) = withContext(Dispatchers.IO) {
        for (folder in items.map { it.originalFolder }.distinct()) {
            runCatching { java.io.File(folder).mkdirs() }
        }
    }

    @SuppressLint("InlinedApi")
    @RequiresApi(Build.VERSION_CODES.R)
    suspend fun trashedItems(): List<TrashedItem> = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_EXPIRES,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.VOLUME_NAME,
        )
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns.DATE_EXPIRES))
            putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
        }
        val result = ArrayList<TrashedItem>()
        for (volume in MediaStore.getExternalVolumeNames(context)) {
            val collection = MediaStore.Files.getContentUri(volume)
            context.contentResolver.query(collection, projection, args, null)?.use { c ->
                val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val name = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val data = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                val size = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val expires = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_EXPIRES)
                val mime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val mediaType = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                while (c.moveToNext()) {
                    val path = c.getString(data) ?: continue
                    val type = c.getInt(mediaType)
                    result += TrashedItem(
                        uri = ContentUris.withAppendedId(collectionFor(volume, type), c.getLong(id)),
                        displayName = originalName(c.getString(name) ?: path.substringAfterLast('/')),
                        originalFolder = originalFolder(path),
                        size = c.getLong(size),
                        // DATE_EXPIRES is in seconds.
                        expiresAt = c.getLong(expires) * 1000,
                        mimeType = c.getString(mime),
                        isImageOrVideo = type == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE ||
                            type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                    )
                }
            }
        }
        result
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun queryUris(paths: List<String>): Map<String, Uri> {
        if (paths.isEmpty()) return emptyMap()
        val out = HashMap<String, Uri>()
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        // Chunked to stay below SQLite's variable limit.
        for (chunk in paths.chunked(500)) {
            val selection = MediaStore.MediaColumns.DATA + " IN (" + chunk.joinToString(",") { "?" } + ")"
            context.contentResolver.query(
                collection,
                arrayOf(
                    MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.VOLUME_NAME,
                    MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.IS_PENDING,
                ),
                selection,
                chunk.toTypedArray(),
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    // Files this app just wrote can still be pending; trashing a pending row only
                    // renames it. Leave them out so that prepare() scans (and thereby finalises) them.
                    if (c.getInt(4) != 0) continue
                    val volume = c.getString(2) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                    out[c.getString(1)] = ContentUris.withAppendedId(collectionFor(volume, c.getInt(3)), c.getLong(0))
                }
            }
        }
        return out
    }

    /** Trash/delete requests reject Files URIs for media; use the media collection instead. */
    private fun collectionFor(volume: String, mediaType: Int): Uri = when (mediaType) {
        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> MediaStore.Images.Media.getContentUri(volume)
        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.getContentUri(volume)
        MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaStore.Audio.Media.getContentUri(volume)
        else -> MediaStore.Files.getContentUri(volume)
    }

    /** Maps a Files URI (as the media scanner returns it) to its media collection. */
    private fun mediaUriFor(uri: Uri): Uri {
        val id = ContentUris.parseId(uri)
        val volume = uri.pathSegments.firstOrNull() ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
        if (isMediaUri(uri)) return uri
        val type = context.contentResolver.query(ContentUris.withAppendedId(MediaStore.Files.getContentUri(volume), id), arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getInt(0) else null } ?: return uri
        return ContentUris.withAppendedId(collectionFor(volume, type), id)
    }

    private suspend fun scan(path: String): Uri? = withTimeoutOrNull(15_000) {
        suspendCancellableCoroutine { cont ->
            MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, uri -> cont.resume(uri) }
        }
    }

    companion object {
        private val trashedPrefix = Regex("""^\.trashed-\d+-""")

        /** Trashed files are renamed to ".trashed-<expiry>-<name>"; show the original name. */
        fun originalName(name: String): String = name.replace(trashedPrefix, "")

        /** Newer Android versions keep trashed files under "<volume>/.trash-storage/<original folder>". */
        fun originalFolder(path: String): String = path.substringBeforeLast('/').replaceFirst("/.trash-storage/", "/").removeSuffix("/.trash-storage")

        fun isMediaUri(uri: Uri): Boolean = uri.pathSegments.any { it == "images" || it == "video" || it == "audio" }
    }
}
