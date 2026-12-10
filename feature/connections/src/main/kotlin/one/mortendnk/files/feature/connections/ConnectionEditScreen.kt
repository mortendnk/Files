/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.connections

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import one.mortendnk.files.core.data.connections.AuthType
import one.mortendnk.files.core.filesystem.remote.Protocol

/** Private keys larger than this are not keys. */
private const val MAX_KEY_BYTES = 64 * 1024

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionEditScreen(onBack: () -> Unit, viewModel: ConnectionEditViewModel = hiltViewModel()) {
    val f by viewModel.form.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.events.collect { if (it is EditEvent.Saved) onBack() } }
    val pickKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readNBytesCompat(MAX_KEY_BYTES + 1)
                if (bytes.size > MAX_KEY_BYTES) null else bytes.decodeToString()
            }
        }.getOrNull()
        if (text != null) viewModel.update { it.copy(privateKey = text) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (f.id == 0L) R.string.connections_add else R.string.connections_edit)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.connections_back)) }
                },
                actions = {
                    TextButton(onClick = viewModel::save, enabled = f.canSave) { Text(stringResource(R.string.connections_save)) }
                },
            )
        },
    ) { padding ->
        if (!f.loaded) return@Scaffold
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ProtocolField(f.protocol) { p -> viewModel.update { it.copy(protocol = p) } }
            if (f.isPlaintext) Warning(stringResource(R.string.connections_plaintext_warning))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = f.host, onValueChange = { v -> viewModel.update { it.copy(host = v) } },
                    label = { Text(stringResource(R.string.connections_host)) },
                    isError = f.hostError, singleLine = true, modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = f.port, onValueChange = { v -> viewModel.update { it.copy(port = v.filter(Char::isDigit).take(5)) } },
                    label = { Text(stringResource(R.string.connections_port)) },
                    placeholder = { Text(f.protocol.defaultPort.toString()) },
                    isError = f.portError, singleLine = true, modifier = Modifier.width(110.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            OutlinedTextField(
                value = f.name, onValueChange = { v -> viewModel.update { it.copy(name = v) } },
                label = { Text(stringResource(R.string.connections_name)) },
                placeholder = { Text(f.host) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )

            // Authentication
            val authChoices = buildList {
                add(AuthType.PASSWORD)
                if (f.protocol == Protocol.SFTP) add(AuthType.KEY)
                if (f.protocol == Protocol.SMB) add(AuthType.GUEST)
                if (f.protocol != Protocol.SFTP && f.protocol != Protocol.SMB) add(AuthType.ANONYMOUS)
            }
            val auth = if (f.authType in authChoices) f.authType else AuthType.PASSWORD
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                authChoices.forEach { a ->
                    FilterChip(
                        selected = auth == a, onClick = { viewModel.update { it.copy(authType = a) } },
                        label = {
                            Text(stringResource(when (a) {
                                AuthType.PASSWORD -> R.string.connections_auth_password
                                AuthType.KEY -> R.string.connections_auth_key
                                AuthType.GUEST -> R.string.connections_auth_guest
                                AuthType.ANONYMOUS -> R.string.connections_auth_anonymous
                            }))
                        },
                    )
                }
            }
            if (auth == AuthType.PASSWORD || auth == AuthType.KEY) {
                OutlinedTextField(
                    value = f.username, onValueChange = { v -> viewModel.update { it.copy(username = v) } },
                    label = { Text(stringResource(R.string.connections_username)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            }
            val keptText = stringResource(R.string.connections_secret_kept)
            val keepHint: (@Composable () -> Unit)? = if (f.hasStoredSecret) { { Text(keptText) } } else null
            if (auth == AuthType.PASSWORD) {
                SecretField(f.password, stringResource(R.string.connections_password), keepHint) { v -> viewModel.update { it.copy(password = v) } }
            }
            if (auth == AuthType.KEY) {
                OutlinedButton(onClick = { pickKey.launch(arrayOf("*/*")) }) {
                    Text(stringResource(if (f.privateKey.isBlank()) R.string.connections_pick_key else R.string.connections_key_loaded))
                }
                if (f.hasStoredSecret && f.privateKey.isBlank()) Text(keptText, style = MaterialTheme.typography.bodySmall)
                SecretField(f.passphrase, stringResource(R.string.connections_passphrase), null) { v -> viewModel.update { it.copy(passphrase = v) } }
            }

            // Protocol specific
            when (f.protocol) {
                Protocol.SMB -> {
                    OutlinedTextField(
                        value = f.domain, onValueChange = { v -> viewModel.update { it.copy(domain = v) } },
                        label = { Text(stringResource(R.string.connections_domain)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    PathField(f.path, stringResource(R.string.connections_path_smb)) { v -> viewModel.update { it.copy(path = v) } }
                    SwitchRow(stringResource(R.string.connections_smb_encrypt), null, f.smbEncrypt) { v -> viewModel.update { it.copy(smbEncrypt = v) } }
                    SwitchRow(stringResource(R.string.connections_smb_unsigned), stringResource(R.string.connections_smb_unsigned_summary), f.smbAllowUnsigned) { v ->
                        viewModel.update { it.copy(smbAllowUnsigned = v) }
                    }
                    if (f.smbAllowUnsigned) Warning(stringResource(R.string.connections_smb_unsigned_warning))
                }
                Protocol.SFTP -> PathField(f.path, stringResource(R.string.connections_path)) { v -> viewModel.update { it.copy(path = v) } }
                Protocol.FTP, Protocol.FTPS_EXPLICIT, Protocol.FTPS_IMPLICIT -> {
                    PathField(f.path, stringResource(R.string.connections_path)) { v -> viewModel.update { it.copy(path = v) } }
                    SwitchRow(stringResource(R.string.connections_ftp_passive), null, f.ftpPassive) { v -> viewModel.update { it.copy(ftpPassive = v) } }
                    EncodingField(f.ftpEncoding) { v -> viewModel.update { it.copy(ftpEncoding = v) } }
                }
                Protocol.WEBDAV, Protocol.WEBDAVS -> {
                    PathField(f.path, stringResource(R.string.connections_path_webdav)) { v -> viewModel.update { it.copy(path = v) } }
                    if (f.protocol == Protocol.WEBDAV && auth == AuthType.PASSWORD) {
                        SwitchRow(stringResource(R.string.connections_basic_http), stringResource(R.string.connections_basic_http_summary), f.webdavAllowBasicHttp) { v ->
                            viewModel.update { it.copy(webdavAllowBasicHttp = v) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < max) {
        val n = read(buf, 0, minOf(buf.size, max - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProtocolField(selected: Protocol, onSelect: (Protocol) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selected.label(), onValueChange = {}, readOnly = true,
            label = { Text(stringResource(R.string.connections_protocol)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.exposedDropdownSize()) {
            Protocol.entries.forEach { p ->
                DropdownMenuItem(text = { Text(p.label()) }, onClick = { onSelect(p); expanded = false })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EncodingField(selected: String, onSelect: (String) -> Unit) {
    val choices = listOf("UTF-8", "ISO-8859-1", "windows-1252", "Shift_JIS", "GBK", "Big5", "EUC-KR", "windows-1251")
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selected, onValueChange = {}, readOnly = true,
            label = { Text(stringResource(R.string.connections_encoding)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.exposedDropdownSize()) {
            choices.forEach { c -> DropdownMenuItem(text = { Text(c) }, onClick = { onSelect(c); expanded = false }) }
        }
    }
}

@Composable
private fun PathField(value: String, label: String, onChange: (String) -> Unit) = OutlinedTextField(
    value = value, onValueChange = onChange, label = { Text(label) }, placeholder = { Text("/") },
    singleLine = true, modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun SecretField(value: String, label: String, supporting: (@Composable () -> Unit)?, onChange: (String) -> Unit) = OutlinedTextField(
    value = value, onValueChange = onChange, label = { Text(label) }, supportingText = supporting,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    singleLine = true, modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun SwitchRow(title: String, summary: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun Warning(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Warning, null)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
