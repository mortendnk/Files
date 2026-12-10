/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsPath
import java.io.File
import java.io.InputStream

/**
 * Something the viewer can show: a file from any provider (also inside archives and on servers),
 * or a content:// URI handed to us by another app. Content is always streamed; nothing is
 * downloaded completely unless a decoder needs random access (PDF).
 */
sealed interface ViewerSource {
    val name: String
    val size: Long
    /** Opens the content at [offset]. Blocking; call from an IO thread. */
    fun open(offset: Long = 0): InputStream
    /** A local file with the same content, when one exists without copying. */
    val localFile: File?
    /** Whether saving back is possible. */
    val writable: Boolean

    class Fs(val path: FsPath, override val size: Long, private val registry: FileSystemRegistry, override val writable: Boolean) : ViewerSource {
        override val name: String get() = path.name
        override fun open(offset: Long): InputStream = runBlocking { registry.get(path.fs).openRead(path.path, offset) }
        override val localFile: File? get() = if (path.fs == FileSystemId.Local) File(path.path) else null
    }

    class Content(val uri: Uri, private val resolver: ContentResolver) : ViewerSource {
        private val meta: Pair<String, Long> by lazy {
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) (c.getString(0) ?: "") to (if (c.isNull(1)) -1L else c.getLong(1)) else null
                }
            }.getOrNull() ?: ((uri.lastPathSegment ?: "") to -1L)
        }
        override val name: String get() = meta.first.substringAfterLast('/')
        override val size: Long get() = meta.second
        override fun open(offset: Long): InputStream {
            val input = resolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(uri.toString())
            var left = offset
            while (left > 0) {
                val n = input.skip(left)
                if (n <= 0) break
                left -= n
            }
            return input
        }
        override val localFile: File? get() = null
        override val writable: Boolean get() = false
    }
}
