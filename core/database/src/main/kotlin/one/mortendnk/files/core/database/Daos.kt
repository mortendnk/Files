/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY position, name")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Update
    suspend fun update(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE path = :path)")
    fun observeIsBookmarked(path: String): Flow<Boolean>

    @Query("DELETE FROM bookmarks WHERE path = :path")
    suspend fun deleteByPath(path: String)
}

@Dao
interface ConnectionDao {
    @Query("SELECT * FROM connections ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<ConnectionEntity>>

    @Query("SELECT * FROM connections WHERE id = :id")
    suspend fun get(id: Long): ConnectionEntity?

    @Insert
    suspend fun insert(connection: ConnectionEntity): Long

    @Update
    suspend fun update(connection: ConnectionEntity)

    @Query("DELETE FROM connections WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface TrustDao {
    @Query("SELECT * FROM known_host_keys WHERE host = :host AND port = :port")
    suspend fun hostKeys(host: String, port: Int): List<KnownHostKeyEntity>

    @Upsert
    suspend fun saveHostKey(key: KnownHostKeyEntity)

    @Query("DELETE FROM known_host_keys WHERE host = :host AND port = :port")
    suspend fun forgetHostKeys(host: String, port: Int)

    @Query("SELECT * FROM trusted_certificates WHERE host = :host AND port = :port")
    suspend fun certificate(host: String, port: Int): TrustedCertificateEntity?

    @Upsert
    suspend fun saveCertificate(cert: TrustedCertificateEntity)

    @Query("DELETE FROM trusted_certificates WHERE host = :host AND port = :port")
    suspend fun forgetCertificate(host: String, port: Int)
}

@Dao
interface PhotoHashDao {
    @Query("SELECT * FROM photo_hashes WHERE mediaId IN (:ids)")
    suspend fun get(ids: List<Long>): List<PhotoHashEntity>

    @Upsert
    suspend fun save(hashes: List<PhotoHashEntity>)

    @Query("DELETE FROM photo_hashes WHERE mediaId NOT IN (:keep)")
    suspend fun retainOnly(keep: List<Long>)
}
