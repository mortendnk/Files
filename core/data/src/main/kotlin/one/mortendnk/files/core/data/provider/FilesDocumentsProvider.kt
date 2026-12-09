/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.provider

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.data.connections.ConnectionRepository
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileTypes
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.WriteMode
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Exposes saved network connections (and files inside archives) to other apps through the system
 * file picker, and backs the content:// URIs the app hands out for "share" and "open with".
 *
 * Only documents reachable from a saved connection are served; a document id is a serialized
 * [FsPath] and is re-validated before use. Local storage is not exposed here (other apps have the
 * platform's own provider for that).
 */
class FilesDocumentsProvider : DocumentsProvider() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun registry(): FileSystemRegistry
        fun connections(): ConnectionRepository
    }

    private val deps by lazy {
        EntryPointAccessors.fromApplication(requireNotNull(context).applicationContext, Deps::class.java)
    }

    private val ioThread by lazy { HandlerThread("documents-io").apply { start() } }

    override fun onCreate(): Boolean = true

    private fun parse(documentId: String): FsPath {
        val path = runCatching { FsPath.parse(documentId) }.getOrNull() ?: throw FileNotFoundException(documentId)
        // Normalized form only: no "..", no doubled slashes smuggled in through a crafted id.
        if (FsPath.normalize(path.path) != path.path) throw FileNotFoundException(documentId)
        if (path.fs == one.mortendnk.files.core.filesystem.FileSystemId.Local ||
            path.fs == one.mortendnk.files.core.filesystem.FileSystemId.Root
        ) throw FileNotFoundException(documentId)
        return path
    }

    private fun <T> blocking(block: suspend () -> T): T = try {
        runBlocking { block() }
    } catch (e: FsException.NotFound) {
        throw FileNotFoundException(e.message)
    } catch (e: FsException) {
        throw IllegalStateException(e.message, e)
    }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: ROOT_COLUMNS)
        val connections = blocking { deps.connections().observe().first() }
        for (c in connections) {
            cursor.newRow()
                .add(Root.COLUMN_ROOT_ID, c.id.toString())
                .add(Root.COLUMN_DOCUMENT_ID, c.startPath.serialize())
                .add(Root.COLUMN_TITLE, c.name)
                .add(Root.COLUMN_SUMMARY, "${c.protocol.scheme}://${c.host}")
                .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD)
                .add(Root.COLUMN_ICON, android.R.drawable.ic_menu_upload)
        }
        return cursor
    }

    private fun MatrixCursor.add(entry: FileEntry) {
        val writable = !entry.path.isRoot
        var flags = 0
        if (entry.isDirectory) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        else if (writable) flags = flags or Document.FLAG_SUPPORTS_WRITE
        if (writable) flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        newRow()
            .add(Document.COLUMN_DOCUMENT_ID, entry.path.serialize())
            .add(Document.COLUMN_DISPLAY_NAME, entry.name.ifEmpty { "/" })
            .add(Document.COLUMN_MIME_TYPE, if (entry.isDirectory) Document.MIME_TYPE_DIR else entry.mimeType ?: FileTypes.fromName(entry.name).mimeType)
            .add(Document.COLUMN_SIZE, entry.size)
            .add(Document.COLUMN_LAST_MODIFIED, entry.lastModified)
            .add(Document.COLUMN_FLAGS, flags)
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val path = parse(documentId)
        val entry = blocking { deps.registry().get(path.fs).stat(path.path) }
        return MatrixCursor(projection ?: DOCUMENT_COLUMNS).apply { add(entry) }
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val path = parse(parentDocumentId)
        val entries = blocking { deps.registry().get(path.fs).list(path.path) }
        return MatrixCursor(projection ?: DOCUMENT_COLUMNS).apply { entries.forEach { add(it) } }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        runCatching { parse(documentId).isWithin(parse(parentDocumentId)) }.getOrDefault(false)

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val path = parse(documentId)
        val fs = blocking { deps.registry().get(path.fs) }
        val storage = requireNotNull(context).getSystemService(StorageManager::class.java)
        return when (ParcelFileDescriptor.parseMode(mode)) {
            ParcelFileDescriptor.MODE_READ_ONLY -> {
                val size = blocking { fs.stat(path.path).size }
                storage.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, ReadCallback(size) { offset ->
                    runBlocking { fs.openRead(path.path, offset) }
                }, Handler(ioThread.looper))
            }
            else -> {
                // Writes stream through a pipe into the file system's normal write path.
                val (read, write) = ParcelFileDescriptor.createReliablePipe()
                val append = mode.contains('a')
                Thread {
                    try {
                        ParcelFileDescriptor.AutoCloseInputStream(read).use { input ->
                            runBlocking { fs.openWrite(path.path, if (append) WriteMode.APPEND else WriteMode.OVERWRITE) }.use { out ->
                                input.copyTo(out)
                            }
                        }
                    } catch (e: Exception) {
                        runCatching { read.closeWithError(e.message ?: "write failed") }
                    }
                }.start()
                write
            }
        }
    }

    /** Serves reads at arbitrary offsets by reopening the remote stream when a reader seeks. */
    private class ReadCallback(private val size: Long, private val open: (Long) -> InputStream) : ProxyFileDescriptorCallback() {
        private var stream: InputStream? = null
        private var position = -1L

        override fun onGetSize(): Long = size

        override fun onRead(offset: Long, length: Int, data: ByteArray): Int = try {
            if (stream == null || position != offset) {
                runCatching { stream?.close() }
                stream = open(offset)
                position = offset
            }
            var done = 0
            while (done < length) {
                val n = stream!!.read(data, done, length - done)
                if (n < 0) break
                done += n
            }
            position += done
            done
        } catch (e: Exception) {
            throw ErrnoException("read", OsConstants.EIO)
        }

        override fun onRelease() {
            runCatching { stream?.close() }
        }
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parent = parse(parentDocumentId)
        val child = runCatching { parent.child(displayName) }.getOrElse { throw FileNotFoundException(displayName) }
        blocking {
            val fs = deps.registry().get(child.fs)
            if (mimeType == Document.MIME_TYPE_DIR) fs.createDirectory(child.path)
            else fs.openWrite(child.path, WriteMode.CREATE_NEW).close()
        }
        return child.serialize()
    }

    override fun deleteDocument(documentId: String) {
        val path = parse(documentId)
        // Other apps may delete single files or empty folders; never recursive.
        blocking { deps.registry().get(path.fs).delete(path.path) }
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val path = parse(documentId)
        val target = runCatching { requireNotNull(path.parent).child(displayName) }.getOrElse { throw FileNotFoundException(displayName) }
        blocking { deps.registry().get(path.fs).rename(path.path, target.path, replace = false) }
        return target.serialize()
    }

    override fun getDocumentType(documentId: String): String {
        val path = parse(documentId)
        val entry = blocking { deps.registry().get(path.fs).stat(path.path) }
        return if (entry.isDirectory) Document.MIME_TYPE_DIR else FileTypes.fromName(entry.name).mimeType
    }

    companion object {
        fun authority(context: Context) = context.packageName + ".documents"

        private val ROOT_COLUMNS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_FLAGS, Root.COLUMN_ICON,
        )
        private val DOCUMENT_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
        )
    }
}
