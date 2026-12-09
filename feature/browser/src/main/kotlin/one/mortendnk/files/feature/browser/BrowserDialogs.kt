/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import one.mortendnk.files.core.common.ByteFormat
import one.mortendnk.files.core.data.jobs.ConflictRequest
import one.mortendnk.files.core.designsystem.FileThumbnail
import one.mortendnk.files.core.designsystem.Spacing
import one.mortendnk.files.core.filesystem.ConflictChoice
import one.mortendnk.files.core.filesystem.ConflictDecision
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.PathSafety

@Composable
internal fun BrowserDialogs(dialog: BrowserDialog?, state: BrowserUiState, vm: BrowserViewModel) {
    when (dialog) {
        null -> Unit
        BrowserDialog.CreateFolder -> NameDialog(
            title = stringResource(R.string.browser_new_folder),
            initial = "",
            existing = state.visibleEntries.map { it.name }.toSet(),
            onDismiss = vm::dismissDialog,
            onConfirm = vm::createFolder,
        )
        BrowserDialog.CreateFile -> NameDialog(
            title = stringResource(R.string.browser_new_file),
            initial = "",
            existing = state.visibleEntries.map { it.name }.toSet(),
            onDismiss = vm::dismissDialog,
            onConfirm = vm::createFile,
        )
        is BrowserDialog.Rename -> NameDialog(
            title = stringResource(R.string.browser_rename),
            initial = dialog.entry.name,
            existing = state.visibleEntries.map { it.name }.toSet() - dialog.entry.name,
            selectStem = !dialog.entry.isDirectory,
            onDismiss = vm::dismissDialog,
            onConfirm = { vm.rename(dialog.entry, it) },
        )
        is BrowserDialog.BatchRename -> BatchRenameDialog(dialog.entries, vm)
        is BrowserDialog.ConfirmDeleteForever -> DeleteForeverDialog(dialog, vm)
        is BrowserDialog.TrashFallback -> AlertDialog(
            onDismissRequest = vm::dismissDialog,
            icon = { Icon(Icons.Outlined.WarningAmber, null) },
            title = { Text(stringResource(R.string.browser_trash_fallback_title)) },
            text = {
                Text(pluralStringResource(R.plurals.browser_trash_fallback_message, dialog.paths.size, dialog.paths.size))
            },
            confirmButton = {
                TextButton(
                    onClick = { vm.requestDeleteForever(dialog.paths) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.browser_delete_forever_ellipsis)) }
            },
            dismissButton = { TextButton(onClick = vm::dismissDialog) { Text(stringResource(R.string.browser_keep)) } },
        )
        is BrowserDialog.Actions -> ActionsSheet(dialog.entry, state, vm)
    }
}

/** Name input with live validation (invalid characters, duplicates) and the stem pre-selected. */
@Composable
private fun NameDialog(
    title: String,
    initial: String,
    existing: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    selectStem: Boolean = false,
) {
    val stemEnd = if (selectStem) initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length else initial.length
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, stemEnd))) }
    val name = value.text.trim()
    val error = when {
        name.isEmpty() -> null
        !PathSafety.isValidName(name) -> stringResource(R.string.browser_name_invalid)
        name in existing -> stringResource(R.string.browser_name_exists)
        else -> null
    }
    val valid = name.isNotEmpty() && error == null && name != initial
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                label = { Text(stringResource(R.string.browser_name)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(name) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = valid) { Text(stringResource(R.string.browser_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) } },
    )
}

@Composable
private fun DeleteForeverDialog(dialog: BrowserDialog.ConfirmDeleteForever, vm: BrowserViewModel) {
    AlertDialog(
        onDismissRequest = vm::dismissDialog,
        icon = { Icon(Icons.Outlined.DeleteForever, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.browser_delete_forever_title)) },
        text = {
            val size = dialog.totalBytes?.let { ByteFormat.format(it) } ?: stringResource(R.string.browser_calculating)
            Text(
                pluralStringResource(R.plurals.browser_delete_forever_message, dialog.itemCount, dialog.itemCount, size),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { vm.confirmDeleteForever(dialog.paths) },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.browser_delete_forever)) }
        },
        dismissButton = { TextButton(onClick = vm::dismissDialog) { Text(stringResource(R.string.browser_cancel)) } },
    )
}

@Composable
private fun BatchRenameDialog(entries: List<FileEntry>, vm: BrowserViewModel) {
    var mode by remember { mutableStateOf(0) }
    var pattern by remember { mutableStateOf("{name}") }
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    val newNames = entries.mapIndexed { i, e ->
        if (mode == 0) BatchRename.apply(e.name, pattern, i, digits = entries.size.toString().length)
        else BatchRename.replace(e.name, find, replace, ignoreCase = true)
    }
    val invalid = newNames.any { !PathSafety.isValidName(it.trim()) } || newNames.toSet().size != newNames.size
    AlertDialog(
        onDismissRequest = vm::dismissDialog,
        title = { Text(stringResource(R.string.browser_batch_rename)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(selected = mode == 0, onClick = { mode = 0 }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                        Text(stringResource(R.string.browser_batch_pattern))
                    }
                    SegmentedButton(selected = mode == 1, onClick = { mode = 1 }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                        Text(stringResource(R.string.browser_batch_replace))
                    }
                }
                if (mode == 0) {
                    OutlinedTextField(
                        value = pattern, onValueChange = { pattern = it }, singleLine = true,
                        label = { Text(stringResource(R.string.browser_batch_pattern)) },
                        supportingText = { Text(stringResource(R.string.browser_batch_pattern_help)) },
                    )
                } else {
                    OutlinedTextField(value = find, onValueChange = { find = it }, singleLine = true, label = { Text(stringResource(R.string.browser_batch_find)) })
                    OutlinedTextField(value = replace, onValueChange = { replace = it }, singleLine = true, label = { Text(stringResource(R.string.browser_batch_replace_with)) })
                }
                HorizontalDivider()
                LazyColumn(Modifier.heightIn(max = 180.dp)) {
                    items(entries.zip(newNames)) { (e, n) ->
                        Text("${e.name} → $n", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    }
                }
                if (invalid) Text(stringResource(R.string.browser_batch_invalid), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.batchRename(entries, newNames) }, enabled = !invalid) { Text(stringResource(R.string.browser_rename)) }
        },
        dismissButton = { TextButton(onClick = vm::dismissDialog) { Text(stringResource(R.string.browser_cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionsSheet(entry: FileEntry, state: BrowserUiState, vm: BrowserViewModel) {
    ModalBottomSheet(onDismissRequest = vm::dismissDialog) {
        Column(Modifier.navigationBarsPadding().padding(bottom = Spacing.l)) {
            ListItem(
                leadingContent = { FileThumbnail(entry.category(), entry.thumbnailModel()) },
                headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis) },
                supportingContent = { Text(entry.details()) },
            )
            HorizontalDivider()
            fun act(block: () -> Unit): () -> Unit = { vm.dismissDialog(); block() }
            if (!entry.isDirectory) {
                SheetAction(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.browser_open_with), onClick = act { vm.openWith(entry) })
                SheetAction(Icons.Outlined.Share, stringResource(R.string.browser_share), onClick = act { vm.share(listOf(entry.path)) })
            }
            SheetAction(Icons.Outlined.ContentCopy, stringResource(R.string.browser_copy)) {
                vm.dismissDialog(); vm.toggleSelection(entry); vm.copySelection()
            }
            SheetAction(Icons.Outlined.ContentCut, stringResource(R.string.browser_cut)) {
                vm.dismissDialog(); vm.toggleSelection(entry); vm.cutSelection()
            }
            SheetAction(Icons.Outlined.DriveFileRenameOutline, stringResource(R.string.browser_rename)) {
                vm.showDialog(BrowserDialog.Rename(entry))
            }
            if (entry.isDirectory) {
                SheetAction(Icons.Outlined.AddToHomeScreen, stringResource(R.string.browser_add_to_home), onClick = act { vm.pinShortcut(entry) })
            }
            SheetAction(Icons.Outlined.Info, stringResource(R.string.browser_properties), onClick = act { vm.properties(entry.path) })
            HorizontalDivider()
            // Both deletion actions directly in the sheet; permanent deletion always confirms.
            if (state.trashAvailable) {
                SheetAction(Icons.Outlined.Delete, stringResource(R.string.browser_delete)) { vm.deleteToTrash(listOf(entry.path)) }
            }
            SheetAction(Icons.Outlined.DeleteForever, stringResource(R.string.browser_delete_forever_ellipsis), destructive = true) {
                vm.requestDeleteForever(listOf(entry.path))
            }
        }
    }
}

@Composable
private fun SheetAction(icon: ImageVector, label: String, destructive: Boolean = false, onClick: () -> Unit) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    ListItem(
        leadingContent = { Icon(icon, null, tint = color) },
        headlineContent = { Text(label, color = color) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    )
}

/** Conflict while copying/moving: overwrite, keep both (rename), skip; optionally for all. */
@Composable
internal fun ConflictDialog(request: ConflictRequest) {
    var applyToAll by remember(request) { mutableStateOf(false) }
    fun answer(choice: ConflictChoice) = request.answer.complete(ConflictDecision(choice, applyToAll))
    AlertDialog(
        onDismissRequest = { answer(ConflictChoice.SKIP) },
        title = { Text(stringResource(R.string.browser_conflict_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.browser_conflict_message, request.source.name))
                Text(
                    stringResource(R.string.browser_conflict_existing, request.existing.details()),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(R.string.browser_conflict_new, request.source.details()),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = applyToAll, onCheckedChange = { applyToAll = it })
                    Text(stringResource(R.string.browser_conflict_apply_all))
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { answer(ConflictChoice.SKIP) }) { Text(stringResource(R.string.browser_conflict_skip)) }
                TextButton(onClick = { answer(ConflictChoice.RENAME) }) { Text(stringResource(R.string.browser_conflict_keep_both)) }
                TextButton(
                    onClick = { answer(ConflictChoice.OVERWRITE) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.browser_conflict_replace)) }
            }
        },
    )
}
