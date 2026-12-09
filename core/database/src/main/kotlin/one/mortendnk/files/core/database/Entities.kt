/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "bookmarks", indices = [Index(value = ["path"], unique = true)])
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Serialized FsPath. */
    val path: String,
    val position: Int = 0,
)

/**
 * A saved network connection. Secrets (password, private key, key passphrase) are NOT stored here
 * in plain text: [encryptedSecret] holds an AES-GCM blob produced by core:security with a key that
 * lives in the Android Keystore and never leaves it.
 */
@Entity(tableName = "connections")
data class ConnectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** smb, sftp, ftp, ftps_explicit, ftps_implicit, webdav, webdavs */
    val protocol: String,
    val host: String,
    val port: Int,
    val username: String,
    /** Start path / share ("/" for none). */
    val path: String,
    /** password | key | keyboard_interactive | guest | anonymous */
    val authType: String,
    val encryptedSecret: ByteArray? = null,
    /** Non-secret per-protocol options as JSON (encoding, passive mode, domain, ...). */
    val optionsJson: String = "{}",
    val createdAt: Long = System.currentTimeMillis(),
) {
    override fun equals(other: Any?): Boolean = other is ConnectionEntity && other.id == id &&
        other.name == name && other.protocol == protocol && other.host == host && other.port == port &&
        other.username == username && other.path == path && other.authType == authType &&
        other.optionsJson == optionsJson && (other.encryptedSecret contentEquals encryptedSecret)

    override fun hashCode(): Int = id.hashCode()
}

/** SSH host keys the user accepted (trust on first use). */
@Entity(tableName = "known_host_keys", primaryKeys = ["host", "port", "keyType"])
data class KnownHostKeyEntity(
    val host: String,
    val port: Int,
    val keyType: String,
    /** SHA256 fingerprint in OpenSSH format ("SHA256:base64"). */
    val fingerprint: String,
    val acceptedAt: Long = System.currentTimeMillis(),
)

/** TLS certificates the user accepted although the system does not trust them (FTPS/WebDAV). */
@Entity(tableName = "trusted_certificates", primaryKeys = ["host", "port"])
data class TrustedCertificateEntity(
    val host: String,
    val port: Int,
    /** SHA-256 of the DER encoded leaf certificate, hex. */
    val sha256: String,
    val subject: String,
    val notAfter: Long,
    val acceptedAt: Long = System.currentTimeMillis(),
)

/** Perceptual hash cache for "similar photos", keyed by MediaStore id + DATE_MODIFIED. */
@Entity(tableName = "photo_hashes")
data class PhotoHashEntity(
    @PrimaryKey val mediaId: Long,
    val dateModified: Long,
    val dHash: Long,
    val width: Int,
    val height: Int,
)
