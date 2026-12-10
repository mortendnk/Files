/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.browser

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import one.mortendnk.files.core.filesystem.FsException
import java.text.DateFormat
import java.util.Date

/** Button shown with the error, opening the dialog that lets the user decide. */
@Composable
internal fun AccessProblemAction(error: FsException, viewModel: BrowserViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    FilledTonalButton(onClick = { open = true }) {
        Text(stringResource(if (error is FsException.PasswordRequired || error is FsException.WrongPassword) R.string.access_enter_password else R.string.access_review))
    }
    if (!open) return
    when (error) {
        is FsException.PasswordRequired, is FsException.WrongPassword -> ArchivePasswordDialog(
            wrong = error is FsException.WrongPassword,
            onDismiss = { open = false },
            onSubmit = { open = false; viewModel.submitArchivePassword(it) },
        )
        else -> TrustDialog(error, onDismiss = { open = false }, onTrust = { open = false; viewModel.trustAndRetry(error) })
    }
}

@Composable
private fun TrustDialog(error: FsException, onDismiss: () -> Unit, onTrust: () -> Unit) {
    val changed = error is FsException.HostKeyChanged || (error as? FsException.CertificateUntrusted)?.previousFingerprint != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (changed) R.string.access_changed_title else R.string.access_unknown_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(if (changed) R.string.access_changed_message else R.string.access_unknown_message))
                Spacer(Modifier.height(12.dp))
                when (error) {
                    is FsException.HostKeyUnknown -> {
                        Field(stringResource(R.string.access_host), error.host)
                        Field(stringResource(R.string.access_key_type), error.keyType)
                        Field(stringResource(R.string.access_fingerprint), error.fingerprint, mono = true)
                    }
                    is FsException.HostKeyChanged -> {
                        Field(stringResource(R.string.access_host), error.host)
                        Field(stringResource(R.string.access_key_type), error.keyType)
                        Field(stringResource(R.string.access_fingerprint_new), error.fingerprint, mono = true)
                        Field(stringResource(R.string.access_fingerprint_old), error.storedFingerprint, mono = true)
                    }
                    is FsException.CertificateUntrusted -> {
                        Field(stringResource(R.string.access_host), error.host)
                        Field(stringResource(R.string.access_subject), error.subject)
                        Field(stringResource(R.string.access_issuer), error.issuer)
                        Field(stringResource(R.string.access_valid_until), DateFormat.getDateInstance().format(Date(error.notAfter)))
                        Field(stringResource(R.string.access_fingerprint_new), error.sha256Fingerprint, mono = true)
                        error.previousFingerprint?.let { Field(stringResource(R.string.access_fingerprint_old), it, mono = true) }
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            if (changed) {
                Button(onClick = onTrust, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) {
                    Text(stringResource(R.string.access_trust_anyway))
                }
            } else {
                TextButton(onClick = onTrust) { Text(stringResource(R.string.access_trust)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun Field(label: String, value: String, mono: Boolean = false) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = if (mono) FontFamily.Monospace else null)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun ArchivePasswordDialog(wrong: Boolean, onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    // Not rememberSaveable: the password must not end up in the saved instance state bundle.
    var password by androidx.compose.runtime.remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.access_archive_password)) },
        text = {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.access_password)) },
                isError = wrong,
                supportingText = if (wrong) ({ Text(stringResource(R.string.access_wrong_password)) }) else null,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
            )
        },
        confirmButton = { TextButton(onClick = { onSubmit(password) }, enabled = password.isNotEmpty()) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
