/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.storage

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import one.mortendnk.files.core.filesystem.FsPath
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class VolumeKind { INTERNAL, SD_CARD, USB, OTHER }

data class Volume(
    val root: FsPath,
    val description: String,
    val kind: VolumeKind,
    val totalBytes: Long,
    val freeBytes: Long,
    val removable: Boolean,
)

enum class StandardFolder(val directory: String) {
    DOWNLOADS(Environment.DIRECTORY_DOWNLOADS),
    DCIM(Environment.DIRECTORY_DCIM),
    PICTURES(Environment.DIRECTORY_PICTURES),
    DOCUMENTS(Environment.DIRECTORY_DOCUMENTS),
    MUSIC(Environment.DIRECTORY_MUSIC),
    MOVIES(Environment.DIRECTORY_MOVIES),
}

@Singleton
class StorageRepository @Inject constructor(@ApplicationContext private val context: Context) {

    private val storageManager = context.getSystemService(StorageManager::class.java)

    val primaryRoot: FsPath get() = FsPath.local(Environment.getExternalStorageDirectory().absolutePath)

    fun standardFolder(folder: StandardFolder): FsPath = primaryRoot.child(folder.directory)

    /** Mounted volumes: internal shared storage, SD cards and USB (OTG) drives. */
    suspend fun volumes(): List<Volume> = withContext(Dispatchers.IO) {
        storageManager.storageVolumes
            .filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
            .mapNotNull { v ->
                val dir = directoryOf(v) ?: return@mapNotNull null
                val kind = when {
                    v.isPrimary -> VolumeKind.INTERNAL
                    isUsb(v) -> VolumeKind.USB
                    v.isRemovable -> VolumeKind.SD_CARD
                    else -> VolumeKind.OTHER
                }
                Volume(
                    root = FsPath.local(dir.absolutePath),
                    description = v.getDescription(context),
                    kind = kind,
                    totalBytes = dir.totalSpace,
                    freeBytes = dir.usableSpace,
                    removable = v.isRemovable,
                )
            }
    }

    /** Volume containing [path], if it is local. */
    suspend fun volumeOf(path: FsPath): Volume? = volumes().filter { path.isWithin(it.root) }
        .maxByOrNull { it.root.path.length }

    private fun directoryOf(volume: StorageVolume): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return volume.directory
        if (volume.isPrimary) return Environment.getExternalStorageDirectory()
        // API 26-29: derive the mount point from the app specific directory on that volume
        // ("/storage/XXXX-XXXX/Android/data/<pkg>/files" -> "/storage/XXXX-XXXX").
        val uuid = volume.uuid ?: return null
        return context.getExternalFilesDirs(null).filterNotNull()
            .firstOrNull { it.absolutePath.startsWith("/storage/$uuid/") }
            ?.let { File("/storage/$uuid") }
    }

    private fun isUsb(volume: StorageVolume): Boolean {
        // There is no public API to tell SD from USB; the description is localized but the
        // internal id of USB volumes is "public:<major>,<minor>" for both. Use the media type of
        // the description as a heuristic, defaulting to SD card.
        val description = volume.getDescription(context).lowercase()
        return "usb" in description
    }

    /** Areas where files cannot go to the system trash and only permanent deletion is possible. */
    fun isTrashExcluded(path: FsPath): Boolean {
        val segments = path.segments
        // /storage/emulated/0/Android/data|obb and /storage/XXXX-XXXX/Android/data|obb
        val androidIndex = segments.indexOf("Android")
        return androidIndex in 2..3 && segments.getOrNull(androidIndex + 1) in setOf("data", "obb")
    }
}
