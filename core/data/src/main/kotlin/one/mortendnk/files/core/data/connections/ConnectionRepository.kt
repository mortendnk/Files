/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.connections

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import one.mortendnk.files.core.database.ConnectionDao
import one.mortendnk.files.core.database.ConnectionEntity
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.security.SecretCipher
import javax.inject.Inject
import javax.inject.Singleton

enum class AuthType { PASSWORD, KEY, GUEST, ANONYMOUS }

/** A saved connection without its secret. */
data class Connection(
    val id: Long = 0,
    val name: String,
    val protocol: Protocol,
    val host: String,
    val port: Int = protocol.defaultPort,
    val username: String = "",
    /** Folder to open first, e.g. "/share/folder" for SMB or "/home/user" for SFTP. */
    val path: String = "/",
    val authType: AuthType = AuthType.PASSWORD,
    val options: Map<String, String> = emptyMap(),
    val hasSecret: Boolean = false,
) {
    val fileSystemId: FileSystemId get() = FileSystemId.Remote(id)
    val startPath: FsPath get() = FsPath(fileSystemId, FsPath.normalize(path.ifEmpty { "/" }))
}

/**
 * Secret material entered by the user. Held as CharArray and wiped by [wipe] once stored; it is
 * never logged and never written anywhere except encrypted with the Keystore key.
 */
class ConnectionSecret(val password: CharArray? = null, val privateKey: CharArray? = null, val passphrase: CharArray? = null) {
    fun wipe() {
        password?.fill('\u0000')
        privateKey?.fill('\u0000')
        passphrase?.fill('\u0000')
    }

    override fun toString() = "ConnectionSecret(***)"
}

@Serializable
private class StoredSecret(val p: String? = null, val k: String? = null, val q: String? = null)

@Singleton
class ConnectionRepository @Inject constructor(
    private val dao: ConnectionDao,
    private val cipher: SecretCipher,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun observe(): Flow<List<Connection>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    suspend fun get(id: Long): Connection? = dao.get(id)?.toModel()

    /**
     * Inserts or updates [connection]. A non-null [secret] replaces the stored one; null keeps the
     * existing secret (editing other fields must not require re-entering the password).
     */
    suspend fun save(connection: Connection, secret: ConnectionSecret?): Long = withContext(Dispatchers.IO) {
        val existing = if (connection.id != 0L) dao.get(connection.id) else null
        val blob = when {
            secret != null -> encrypt(secret)
            connection.authType == AuthType.GUEST || connection.authType == AuthType.ANONYMOUS -> null
            else -> existing?.encryptedSecret
        }
        val entity = ConnectionEntity(
            id = connection.id,
            name = connection.name.trim(),
            protocol = connection.protocol.name.lowercase(),
            host = connection.host.trim(),
            port = connection.port,
            username = connection.username,
            path = connection.path.ifEmpty { "/" },
            authType = connection.authType.name.lowercase(),
            encryptedSecret = blob,
            optionsJson = json.encodeToString(connection.options),
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
        )
        secret?.wipe()
        if (existing == null) dao.insert(entity) else { dao.update(entity); entity.id }
    }

    suspend fun delete(id: Long) = dao.delete(id)

    private fun encrypt(secret: ConnectionSecret): ByteArray {
        val plain = json.encodeToString(
            StoredSecret(secret.password?.let(::String), secret.privateKey?.let(::String), secret.passphrase?.let(::String)),
        ).toByteArray()
        return try {
            cipher.encrypt(plain)
        } finally {
            plain.fill(0)
        }
    }

    /** Everything a provider needs, including the decrypted credentials. */
    suspend fun remoteConfig(id: Long): RemoteConfig? = withContext(Dispatchers.IO) {
        val e = dao.get(id) ?: return@withContext null
        val model = e.toModel()
        val stored = e.encryptedSecret?.let { blob ->
            val plain = cipher.decrypt(blob)
            try {
                json.decodeFromString<StoredSecret>(plain.decodeToString())
            } finally {
                plain.fill(0)
            }
        }
        val credentials = when (model.authType) {
            AuthType.GUEST -> Credentials.Guest
            AuthType.ANONYMOUS -> Credentials.Anonymous
            AuthType.KEY -> Credentials.PrivateKey(model.username, stored?.k.orEmpty(), stored?.q?.toCharArray())
            AuthType.PASSWORD -> Credentials.Password(model.username, stored?.p.orEmpty().toCharArray(), model.options["domain"])
        }
        RemoteConfig(model.protocol, model.host, model.port, credentials, model.options)
    }

    private fun ConnectionEntity.toModel() = Connection(
        id = id,
        name = name,
        protocol = Protocol.entries.firstOrNull { it.name.equals(protocol, true) } ?: Protocol.SFTP,
        host = host,
        port = port,
        username = username,
        path = path,
        authType = AuthType.entries.firstOrNull { it.name.equals(authType, true) } ?: AuthType.PASSWORD,
        options = runCatching { json.decodeFromString<Map<String, String>>(optionsJson) }.getOrDefault(emptyMap()),
        hasSecret = encryptedSecret != null,
    )
}
