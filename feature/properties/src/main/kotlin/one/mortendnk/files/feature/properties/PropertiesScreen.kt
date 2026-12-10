/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.properties

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.coroutines.launch
import one.mortendnk.files.core.common.ByteFormat
import one.mortendnk.files.core.data.errors.userMessage
import one.mortendnk.files.core.filesystem.EntryType
import java.text.DateFormat
import java.util.Date

fun NavGraphBuilder.propertiesScreen(onBack: () -> Unit) {
    composable<PropertiesRoute> { PropertiesScreen(onBack) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PropertiesScreen(onBack: () -> Unit, viewModel: PropertiesViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.properties_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.properties_back)) } },
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            s.error?.let { Text(it.userMessage(context), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp)) }
            val e = s.entry ?: return@Column
            val dates = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)
            SelectionContainer {
                Column {
                    Row2(stringResource(R.string.properties_name), e.name.ifEmpty { "/" })
                    Row2(stringResource(R.string.properties_location), s.path.parent?.path ?: "/")
                    Row2(stringResource(R.string.properties_type), when {
                        e.type == EntryType.SYMLINK -> stringResource(R.string.properties_type_link)
                        e.isDirectory -> stringResource(R.string.properties_type_folder)
                        else -> s.type?.mimeType ?: "application/octet-stream"
                    })
                    e.symlinkTarget?.let { Row2(stringResource(R.string.properties_link_target), it) }
                    if (!e.isDirectory) Row2(stringResource(R.string.properties_size), if (e.size < 1024) ByteFormat.format(e.size) else "${ByteFormat.format(e.size)} (${"%,d".format(e.size)} B)")
                    s.folder?.let { f ->
                        Row2(stringResource(R.string.properties_contents),
                            stringResource(R.string.properties_contents_value, f.files, f.folders, ByteFormat.format(f.bytes)) +
                                if (f.done) "" else " …")
                        if (f.errors > 0) Row2("", stringResource(R.string.properties_unreadable, f.errors))
                    }
                    if (e.lastModified > 0) Row2(stringResource(R.string.properties_modified), dates.format(Date(e.lastModified)))
                    e.creationTime?.takeIf { it > 0 }?.let { Row2(stringResource(R.string.properties_created), dates.format(Date(it))) }
                    e.lastAccessTime?.takeIf { it > 0 }?.let { Row2(stringResource(R.string.properties_accessed), dates.format(Date(it))) }
                    e.posix?.let { p ->
                        Row2(stringResource(R.string.properties_owner), listOfNotNull(p.owner ?: p.uid?.toString(), p.group ?: p.gid?.toString()).joinToString(" : "))
                        Row2(stringResource(R.string.properties_mode), "${Permissions.symbolic(p.mode)}  (${"%04o".format(p.mode and 0xFFF)})")
                    }
                }
            }
            e.posix?.let { p -> if (s.canChmod) PermissionEditor(p.mode, viewModel::setMode) }

            if (e.isFile || (e.type == EntryType.SYMLINK && s.folder == null)) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text(stringResource(R.string.properties_checksums), style = MaterialTheme.typography.titleSmall)
                when (val h = s.hashes) {
                    HashState.Idle -> FilledTonalButton(onClick = viewModel::computeHashes, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(stringResource(R.string.properties_compute))
                    }
                    is HashState.Running -> LinearProgressIndicator(progress = { h.progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
                    is HashState.Failed -> Text(h.error.userMessage(context), color = MaterialTheme.colorScheme.error)
                    is HashState.Done -> {
                        val match = viewModel.matchingAlgorithm()
                        h.values.forEach { (alg, value) -> HashRow(alg.label, value, matched = match == alg) }
                        OutlinedTextField(
                            value = s.compareInput, onValueChange = viewModel::setCompareInput,
                            label = { Text(stringResource(R.string.properties_compare)) },
                            supportingText = {
                                if (s.compareInput.isNotBlank()) {
                                    Text(
                                        if (match != null) stringResource(R.string.properties_match, match.label) else stringResource(R.string.properties_no_match),
                                        color = if (match != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    )
                                }
                            },
                            singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Row2(label: String, value: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun HashRow(label: String, value: String, matched: Boolean) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (matched) Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp).width(16.dp))
            }
            SelectionContainer { Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        }
        IconButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, value))) } }) {
            Icon(Icons.Outlined.ContentCopy, stringResource(R.string.properties_copy, label))
        }
    }
}

@Composable
private fun PermissionEditor(mode: Int, onChange: (Int) -> Unit) {
    val who = listOf(R.string.properties_perm_owner to 6, R.string.properties_perm_group to 3, R.string.properties_perm_others to 0)
    val what = listOf(R.string.properties_perm_read to 4, R.string.properties_perm_write to 2, R.string.properties_perm_execute to 1)
    Column(Modifier.padding(vertical = 8.dp)) {
        Row {
            Text("", Modifier.weight(1f))
            what.forEach { (label, _) -> Text(stringResource(label), Modifier.width(72.dp), style = MaterialTheme.typography.labelMedium) }
        }
        who.forEach { (label, shift) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Start) {
                Text(stringResource(label), Modifier.weight(1f))
                what.forEach { (_, bit) ->
                    val mask = bit shl shift
                    Checkbox(
                        checked = mode and mask != 0,
                        onCheckedChange = { checked -> onChange(if (checked) mode or mask else mode and mask.inv()) },
                        modifier = Modifier.width(72.dp),
                    )
                }
            }
        }
    }
}

object Permissions {
    fun symbolic(mode: Int): String = buildString {
        val chars = "rwxrwxrwx"
        for (i in 0 until 9) append(if (mode and (1 shl (8 - i)) != 0) chars[i] else '-')
        // setuid/setgid/sticky
        if (mode and 0x800 != 0) setCharAt(2, if (this[2] == 'x') 's' else 'S')
        if (mode and 0x400 != 0) setCharAt(5, if (this[5] == 'x') 's' else 'S')
        if (mode and 0x200 != 0) setCharAt(8, if (this[8] == 'x') 't' else 'T')
    }
}
