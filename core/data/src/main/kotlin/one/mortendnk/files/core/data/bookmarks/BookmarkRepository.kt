/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.bookmarks

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import one.mortendnk.files.core.database.BookmarkDao
import one.mortendnk.files.core.database.BookmarkEntity
import one.mortendnk.files.core.filesystem.FsPath
import javax.inject.Inject
import javax.inject.Singleton

data class Bookmark(val id: Long, val name: String, val path: FsPath)

@Singleton
class BookmarkRepository @Inject constructor(private val dao: BookmarkDao) {

    val bookmarks: Flow<List<Bookmark>> = dao.observeAll().map { list ->
        list.mapNotNull { e -> runCatching { Bookmark(e.id, e.name, FsPath.parse(e.path)) }.getOrNull() }
    }

    fun isBookmarked(path: FsPath): Flow<Boolean> = dao.observeIsBookmarked(path.serialize())

    suspend fun add(path: FsPath, name: String = path.name.ifEmpty { "/" }) {
        dao.insert(BookmarkEntity(name = name, path = path.serialize()))
    }

    suspend fun remove(path: FsPath) = dao.deleteByPath(path.serialize())

    suspend fun rename(bookmark: Bookmark, name: String) =
        dao.update(BookmarkEntity(id = bookmark.id, name = name, path = bookmark.path.serialize()))
}
