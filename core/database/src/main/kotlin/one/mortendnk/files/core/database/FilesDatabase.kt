/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        BookmarkEntity::class,
        ConnectionEntity::class,
        KnownHostKeyEntity::class,
        TrustedCertificateEntity::class,
        PhotoHashEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class FilesDatabase : RoomDatabase() {
    abstract fun bookmarks(): BookmarkDao
    abstract fun connections(): ConnectionDao
    abstract fun trust(): TrustDao
    abstract fun photoHashes(): PhotoHashDao

    companion object {
        fun create(context: Context): FilesDatabase =
            Room.databaseBuilder(context, FilesDatabase::class.java, "files.db").build()
    }
}
