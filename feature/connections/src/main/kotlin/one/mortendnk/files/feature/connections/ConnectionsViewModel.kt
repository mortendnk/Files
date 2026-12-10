/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.connections

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import one.mortendnk.files.core.data.bookmarks.BookmarkRepository
import one.mortendnk.files.core.data.connections.AuthType
import one.mortendnk.files.core.data.connections.Connection
import one.mortendnk.files.core.data.connections.ConnectionRepository
import one.mortendnk.files.core.data.connections.ConnectionSecret
import one.mortendnk.files.core.data.connections.RoomTrustStore
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.remote.Protocol
import javax.inject.Inject

@HiltViewModel
class ConnectionsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ConnectionRepository,
    private val registry: FileSystemRegistry,
    private val trust: RoomTrustStore,
    private val bookmarks: BookmarkRepository,
) : ViewModel() {
    val connections: StateFlow<List<Connection>> =
        repository.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun delete(connection: Connection) = viewModelScope.launch {
        registry.unmount(connection.fileSystemId)
        trust.forget(connection.host, connection.port)
        repository.delete(connection.id)
    }

    /** A folder picked with the system picker: keep access across reboots and bookmark it. */
    fun addDocumentTree(uri: Uri, onOpen: (FsPath) -> Unit) = viewModelScope.launch {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val root = FsPath(FileSystemId.Document(uri.toString()), "/")
        val name = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifEmpty { null } ?: "Folder"
        bookmarks.add(root, name)
        onOpen(root)
    }
}

/** Editor state. Secrets live here only while the screen is open and are never saved to the bundle. */
data class ConnectionForm(
    val id: Long = 0,
    val name: String = "",
    val protocol: Protocol = Protocol.SFTP,
    val host: String = "",
    val port: String = "",
    val username: String = "",
    val password: String = "",
    val privateKey: String = "",
    val passphrase: String = "",
    val authType: AuthType = AuthType.PASSWORD,
    val path: String = "",
    val domain: String = "",
    val smbAllowUnsigned: Boolean = false,
    val smbEncrypt: Boolean = false,
    val ftpPassive: Boolean = true,
    val ftpEncoding: String = "UTF-8",
    val webdavAllowBasicHttp: Boolean = false,
    val hasStoredSecret: Boolean = false,
    val loaded: Boolean = false,
) {
    val effectivePort: Int get() = port.toIntOrNull() ?: protocol.defaultPort
    val hostError: Boolean get() = host.isNotBlank() && !HOST.matches(host.trim())
    val portError: Boolean get() = port.isNotBlank() && port.toIntOrNull()?.let { it in 1..65535 } != true
    val canSave: Boolean get() = host.isNotBlank() && !hostError && !portError &&
        (authType != AuthType.KEY || privateKey.isNotBlank() || hasStoredSecret)

    /** Protocols where credentials or data travel unencrypted. */
    val isPlaintext: Boolean get() = protocol == Protocol.FTP || protocol == Protocol.WEBDAV

    companion object {
        // Host name, IPv4 or bracket-less IPv6; no scheme, path or whitespace.
        private val HOST = Regex("^[A-Za-z0-9._:-]{1,253}$")
    }
}

fun Protocol.label(): String = when (this) {
    Protocol.SMB -> "SMB"
    Protocol.SFTP -> "SFTP"
    Protocol.FTP -> "FTP"
    Protocol.FTPS_EXPLICIT -> "FTPS (explicit)"
    Protocol.FTPS_IMPLICIT -> "FTPS (implicit)"
    Protocol.WEBDAV -> "WebDAV (http)"
    Protocol.WEBDAVS -> "WebDAV (https)"
}

sealed interface EditEvent {
    data object Saved : EditEvent
}

@HiltViewModel
class ConnectionEditViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ConnectionRepository,
    private val registry: FileSystemRegistry,
) : ViewModel() {
    private val id = savedStateHandle.toRoute<ConnectionEditRoute>().id

    private val _form = MutableStateFlow(ConnectionForm(loaded = id == 0L))
    val form: StateFlow<ConnectionForm> = _form.asStateFlow()

    private val _events = Channel<EditEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        if (id != 0L) viewModelScope.launch {
            val c = repository.get(id) ?: return@launch
            _form.value = ConnectionForm(
                id = c.id, name = c.name, protocol = c.protocol, host = c.host,
                port = if (c.port == c.protocol.defaultPort) "" else c.port.toString(),
                username = c.username, authType = c.authType, path = c.path.takeIf { it != "/" }.orEmpty(),
                domain = c.options["domain"].orEmpty(),
                smbAllowUnsigned = c.options["signing"] == "enabled",
                smbEncrypt = c.options["encrypt"] == "true",
                ftpPassive = c.options["passive"] != "false",
                ftpEncoding = c.options["encoding"] ?: "UTF-8",
                webdavAllowBasicHttp = c.options["allow_basic_http"] == "true",
                hasStoredSecret = c.hasSecret,
                loaded = true,
            )
        }
    }

    fun update(transform: (ConnectionForm) -> ConnectionForm) = _form.update(transform)

    fun save() {
        val f = _form.value
        if (!f.canSave) return
        viewModelScope.launch {
            val options = buildMap {
                when (f.protocol) {
                    Protocol.SMB -> {
                        if (f.domain.isNotBlank()) put("domain", f.domain.trim())
                        if (f.smbAllowUnsigned) put("signing", "enabled")
                        if (f.smbEncrypt) put("encrypt", "true")
                    }
                    Protocol.FTP, Protocol.FTPS_EXPLICIT, Protocol.FTPS_IMPLICIT -> {
                        if (!f.ftpPassive) put("passive", "false")
                        if (f.ftpEncoding != "UTF-8") put("encoding", f.ftpEncoding)
                    }
                    Protocol.WEBDAV, Protocol.WEBDAVS -> {
                        // WebDAV servers live below a URL path; the browser starts at the server's base.
                        if (f.path.isNotBlank()) put("path", f.path.trim())
                        if (f.protocol == Protocol.WEBDAV && f.webdavAllowBasicHttp) put("allow_basic_http", "true")
                    }
                    Protocol.SFTP -> Unit
                }
            }
            val auth = when {
                f.protocol == Protocol.SMB && f.authType == AuthType.GUEST -> AuthType.GUEST
                f.authType == AuthType.ANONYMOUS -> AuthType.ANONYMOUS
                f.protocol == Protocol.SFTP && f.authType == AuthType.KEY -> AuthType.KEY
                else -> AuthType.PASSWORD
            }
            val secret = when (auth) {
                AuthType.PASSWORD -> f.password.takeIf { it.isNotEmpty() }?.let { ConnectionSecret(password = it.toCharArray()) }
                AuthType.KEY -> f.privateKey.takeIf { it.isNotBlank() }?.let {
                    ConnectionSecret(privateKey = it.toCharArray(), passphrase = f.passphrase.takeIf { p -> p.isNotEmpty() }?.toCharArray())
                }
                else -> null
            }
            val isWebDav = f.protocol == Protocol.WEBDAV || f.protocol == Protocol.WEBDAVS
            val connection = Connection(
                id = f.id,
                name = f.name.ifBlank { f.host.trim() },
                protocol = f.protocol,
                host = f.host.trim(),
                port = f.effectivePort,
                username = if (auth == AuthType.GUEST || auth == AuthType.ANONYMOUS) "" else f.username.trim(),
                path = if (isWebDav) "/" else f.path.trim().ifEmpty { "/" },
                authType = auth,
                options = options,
            )
            val savedId = repository.save(connection, secret)
            // Drop the plain text copies held by the form.
            _form.update { it.copy(password = "", privateKey = "", passphrase = "") }
            registry.unmount(FileSystemId.Remote(savedId))
            _events.send(EditEvent.Saved)
        }
    }
}
