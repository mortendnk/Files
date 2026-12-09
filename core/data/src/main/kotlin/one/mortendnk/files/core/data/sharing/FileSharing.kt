/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.sharing

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FileTypes
import one.mortendnk.files.core.filesystem.FsPath
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Builds intents that hand files to other apps. Local files go through a FileProvider; files on
 * network connections and in archives are exposed by the app's own document provider so that
 * they are streamed instead of downloaded first.
 */
@Singleton
class FileSharing @Inject constructor(@ApplicationContext private val context: Context) {

    val authority: String get() = context.packageName + ".fileprovider"

    /** Content URI for [path], or null if the file system cannot be shared yet. */
    fun contentUri(path: FsPath): Uri? = when (path.fs) {
        FileSystemId.Local -> FileProvider.getUriForFile(context, authority, File(path.path))
        else -> RemoteContentUris.forPath(context, path)
    }

    fun mimeOf(path: FsPath): String = FileTypes.fromName(path.name).mimeType

    fun shareIntent(paths: List<FsPath>): Intent? {
        val uris = paths.mapNotNull { contentUri(it) }
        if (uris.isEmpty()) return null
        val mimes = paths.map { mimeOf(it) }.distinct()
        val mime = when {
            mimes.size == 1 -> mimes.single()
            mimes.map { it.substringBefore('/') }.distinct().size == 1 -> mimes.first().substringBefore('/') + "/*"
            else -> "*/*"
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.type = mime
        intent.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(intent, null)
    }

    fun openWithIntent(path: FsPath, chooser: Boolean = true): Intent? {
        val uri = contentUri(path) ?: return null
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeOf(path))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        return if (chooser) Intent.createChooser(intent, null) else intent
    }
}

/** URIs served by the app's DocumentsProvider for non-local files (see :app). */
object RemoteContentUris {
    fun forPath(context: Context, path: FsPath): Uri =
        android.provider.DocumentsContract.buildDocumentUri(context.packageName + ".documents", path.serialize())
}
