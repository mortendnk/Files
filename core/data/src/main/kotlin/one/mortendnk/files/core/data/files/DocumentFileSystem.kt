/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Replaces the "document" provider of Material Files (Copyright (c) 2019 Hai Zhang).
 * See docs/audit/document.md.
 */

package one.mortendnk.files.core.data.files

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import one.mortendnk.files.core.filesystem.Capabilities
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.WriteMode
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * A folder the user granted through the Storage Access Framework (ACTION_OPEN_DOCUMENT_TREE).
 * Paths are resolved name by name from the tree root; document ids are cached per path.
 */
class DocumentFileSystem(
    private val resolver: ContentResolver,
    override val id: FileSystemId.Document,
) : FileSystem {

    private val treeUri: Uri = Uri.parse(id.treeUri)
    private val rootId: String = DocumentsContract.getTreeDocumentId(treeUri)
    private val ids = ConcurrentHashMap<String, String>().apply { put("/", rootId) }

    override val capabilities = Capabilities(append = true, setLastModified = false, atomicReplace = false)

    private fun docUri(docId: String): Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)

    private class Row(val docId: String, val name: String, val mime: String, val size: Long, val modified: Long, val flags: Int)

    private val projection = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
    )

    private fun Cursor.row() = Row(
        docId = getString(0),
        name = getString(1) ?: "",
        mime = getString(2) ?: "application/octet-stream",
        size = if (isNull(3)) 0 else getLong(3),
        modified = if (isNull(4)) 0 else getLong(4),
        flags = if (isNull(5)) 0 else getInt(5),
    )

    private fun query(uri: Uri): List<Row> = try {
        resolver.query(uri, projection, null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.row()) }
        } ?: throw FsException.AccessDenied(uri.toString())
    } catch (e: SecurityException) {
        throw FsException.AccessDenied(id.treeUri, e)
    } catch (e: IllegalArgumentException) {
        throw FsException.NotFound(uri.toString(), e)
    }

    private fun children(docId: String): List<Row> =
        query(DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId))

    private fun self(docId: String): Row = query(docUri(docId)).firstOrNull() ?: throw FsException.NotFound(docId)

    /** Document id of [path], resolving and caching each segment. */
    private fun resolve(path: String): String {
        ids[path]?.let { return it }
        val parentPath = path.substringBeforeLast('/').ifEmpty { "/" }
        val name = path.substringAfterLast('/')
        val parentId = resolve(parentPath)
        val row = children(parentId).firstOrNull { it.name == name } ?: throw FsException.NotFound(path)
        ids[path] = row.docId
        return row.docId
    }

    private fun Row.toEntry(path: String): FileEntry {
        val dir = mime == Document.MIME_TYPE_DIR
        return FileEntry(
            path = FsPath(id, path),
            type = if (dir) EntryType.DIRECTORY else EntryType.FILE,
            size = if (dir) 0 else size,
            lastModified = modified,
            mimeType = mime.takeIf { !dir },
        )
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: FsException) {
            throw e
        } catch (e: FileNotFoundException) {
            throw FsException.NotFound(e.message ?: "", e)
        } catch (e: SecurityException) {
            throw FsException.AccessDenied(id.treeUri, e)
        } catch (e: Exception) {
            throw FsException.Generic(e.message ?: "Storage provider error", e)
        }
    }

    override suspend fun stat(path: String, followLinks: Boolean): FileEntry = io {
        self(resolve(path)).toEntry(path)
    }

    override suspend fun list(path: String): List<FileEntry> = io {
        val docId = resolve(path)
        if (self(docId).mime != Document.MIME_TYPE_DIR) throw FsException.NotADirectory(path)
        children(docId).mapNotNull { r ->
            val child = runCatching { FsPath(id, path).child(r.name) }.getOrNull() ?: return@mapNotNull null
            ids[child.path] = r.docId
            r.toEntry(child.path)
        }
    }

    override suspend fun openRead(path: String, offset: Long): InputStream = io {
        val row = self(resolve(path))
        if (row.mime == Document.MIME_TYPE_DIR) throw FsException.IsADirectory(path)
        val stream = resolver.openInputStream(docUri(row.docId)) ?: throw FsException.AccessDenied(path)
        var left = offset
        while (left > 0) {
            val n = stream.skip(left)
            if (n <= 0) break
            left -= n
        }
        stream
    }

    override suspend fun openWrite(path: String, mode: WriteMode): OutputStream = io {
        val existing = runCatching { resolve(path) }.getOrNull()
        val docId = if (existing != null) {
            if (self(existing).mime == Document.MIME_TYPE_DIR) throw FsException.IsADirectory(path)
            if (mode == WriteMode.CREATE_NEW) throw FsException.AlreadyExists(path)
            existing
        } else {
            create(path, "application/octet-stream")
        }
        val fileMode = when (mode) {
            WriteMode.APPEND -> "wa"
            else -> "wt"
        }
        resolver.openOutputStream(docUri(docId), fileMode) ?: throw FsException.AccessDenied(path)
    }

    /** Creates a document and verifies the provider did not silently pick another name. */
    private fun create(path: String, mime: String): String {
        val parentPath = path.substringBeforeLast('/').ifEmpty { "/" }
        val name = path.substringAfterLast('/')
        val parentId = resolve(parentPath)
        val uri = DocumentsContract.createDocument(resolver, docUri(parentId), mime, name)
            ?: throw FsException.AccessDenied(path)
        val docId = DocumentsContract.getDocumentId(uri)
        val created = self(docId)
        if (created.name != name) {
            // Providers rename on conflict ("name (1)"); that would break the caller's expectations.
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw FsException.AlreadyExists(path)
        }
        ids[path] = docId
        return docId
    }

    override suspend fun createDirectory(path: String) = io {
        if (runCatching { resolve(path) }.isSuccess) throw FsException.AlreadyExists(path)
        create(path, Document.MIME_TYPE_DIR)
        Unit
    }

    override suspend fun delete(path: String) = io {
        val docId = resolve(path)
        val row = self(docId)
        // deleteDocument on a folder is recursive; the contract requires refusing non-empty ones.
        if (row.mime == Document.MIME_TYPE_DIR && children(docId).isNotEmpty()) throw FsException.DirectoryNotEmpty(path)
        if (!DocumentsContract.deleteDocument(resolver, docUri(docId))) throw FsException.AccessDenied(path)
        ids.keys.removeIf { it == path || it.startsWith("$path/") }
        Unit
    }

    override suspend fun rename(from: String, to: String, replace: Boolean) = io {
        val docId = resolve(from)
        val fromParent = from.substringBeforeLast('/').ifEmpty { "/" }
        val toParent = to.substringBeforeLast('/').ifEmpty { "/" }
        val caseOnly = from.equals(to, ignoreCase = true) && from != to
        val target = if (caseOnly) null else runCatching { resolve(to) }.getOrNull()
        if (target != null) {
            if (!replace) throw FsException.AlreadyExists(to)
            if (self(target).mime == Document.MIME_TYPE_DIR) throw FsException.IsADirectory(to)
            DocumentsContract.deleteDocument(resolver, docUri(target))
            ids.remove(to)
        }
        var currentId = docId
        if (fromParent != toParent) {
            val moved = DocumentsContract.moveDocument(resolver, docUri(docId), docUri(resolve(fromParent)), docUri(resolve(toParent)))
                ?: throw FsException.Unsupported("move")
            currentId = DocumentsContract.getDocumentId(moved)
        }
        val newName = to.substringAfterLast('/')
        if (self(currentId).name != newName) {
            val renamed = DocumentsContract.renameDocument(resolver, docUri(currentId), newName)
                ?: throw FsException.Unsupported("rename")
            currentId = DocumentsContract.getDocumentId(renamed)
        }
        ids.keys.removeIf { it == from || it.startsWith("$from/") }
        ids[to] = currentId
        Unit
    }
}

class DocumentFileSystemFactory @Inject constructor(
    @ApplicationContext private val context: Context,
) : FileSystemFactory {
    override fun handles(id: FileSystemId) = id is FileSystemId.Document
    override suspend fun create(id: FileSystemId): FileSystem =
        DocumentFileSystem(context.contentResolver, id as FileSystemId.Document)
}
