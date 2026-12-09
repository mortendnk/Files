/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.trash

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable
import one.mortendnk.files.core.common.ByteFormat
import one.mortendnk.files.core.data.trash.TrashedItem
import one.mortendnk.files.core.designsystem.EmptyState
import one.mortendnk.files.core.designsystem.FileThumbnail
import one.mortendnk.files.core.designsystem.Spacing
import one.mortendnk.files.core.filesystem.FileTypes
import kotlin.math.ceil

@Serializable
data object TrashRoute

fun NavGraphBuilder.trashScreen(onOpenDrawer: () -> Unit, showDrawerButton: () -> Boolean) {
    composable<TrashRoute> { TrashScreen(onOpenDrawer, showDrawerButton()) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TrashScreen(onOpenDrawer: () -> Unit, showDrawerButton: Boolean, viewModel: TrashViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        viewModel.onResult(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { e ->
            when (e) {
                is TrashEvent.Launch -> launcher.launch(IntentSenderRequest.Builder(e.sender).build())
                is TrashEvent.Done -> snackbar.showSnackbar(
                    resources.getQuantityString(
                        if (e.action == TrashAction.RESTORE) R.plurals.trash_restored else R.plurals.trash_deleted,
                        e.count, e.count,
                    ),
                )
            }
        }
    }
    val selecting = state.selection.isNotEmpty()
    BackHandler(enabled = selecting) { viewModel.clearSelection() }

    Scaffold(
        topBar = {
            if (selecting) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    navigationIcon = { IconButton(onClick = viewModel::clearSelection) { Icon(Icons.Filled.Close, stringResource(R.string.trash_clear_selection)) } },
                    title = { Text(pluralStringResource(R.plurals.trash_selected, state.selection.size, state.selection.size)) },
                    actions = {
                        IconButton(onClick = viewModel::selectAll) { Icon(Icons.Outlined.SelectAll, stringResource(R.string.trash_select_all)) }
                        IconButton(onClick = { viewModel.restore() }) { Icon(Icons.Outlined.RestoreFromTrash, stringResource(R.string.trash_restore)) }
                        IconButton(onClick = { viewModel.requestDelete() }) {
                            Icon(Icons.Outlined.DeleteForever, stringResource(R.string.trash_delete_forever), tint = MaterialTheme.colorScheme.error)
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(stringResource(R.string.trash_title)) },
                    navigationIcon = {
                        if (showDrawerButton) IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, stringResource(R.string.trash_open_menu)) }
                    },
                    actions = {
                        if (state.items.isNotEmpty()) {
                            TextButton(onClick = viewModel::requestEmpty, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                                Icon(Icons.Outlined.DeleteSweep, null)
                                Text(stringResource(R.string.trash_empty_action), Modifier.padding(start = Spacing.xs))
                            }
                        }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            when {
                !state.supported -> EmptyState(Icons.Outlined.DeleteForever, stringResource(R.string.trash_unsupported))
                !state.loading && state.items.isEmpty() -> EmptyState(
                    Icons.Outlined.RestoreFromTrash, stringResource(R.string.trash_empty_title),
                    message = stringResource(R.string.trash_empty_message),
                )
                else -> LazyColumn(contentPadding = PaddingValues(bottom = Spacing.xxl)) {
                    item {
                        Text(
                            stringResource(R.string.trash_summary, state.items.size, ByteFormat.format(state.totalBytes)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                        )
                    }
                    items(state.items, key = { it.uri.toString() }) { item ->
                        val selected = item.uri in state.selection
                        TrashRow(item, selected, Modifier.combinedClickable(
                            onClick = { viewModel.toggle(item) },
                            onLongClick = { viewModel.toggle(item) },
                        ))
                    }
                }
            }
        }
    }

    state.confirmDelete?.let { items ->
        AlertDialog(
            onDismissRequest = viewModel::dismissConfirm,
            icon = { Icon(Icons.Outlined.DeleteForever, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.trash_delete_title)) },
            text = {
                Text(pluralStringResource(R.plurals.trash_delete_message, items.size, items.size, ByteFormat.format(items.sumOf { it.size })))
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.trash_delete_forever))
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissConfirm) { Text(stringResource(R.string.trash_cancel)) } },
        )
    }
}

@Composable
private fun TrashRow(item: TrashedItem, selected: Boolean, modifier: Modifier) {
    val daysLeft = ceil((item.expiresAt - System.currentTimeMillis()) / 86_400_000.0).toInt().coerceAtLeast(0)
    ListItem(
        modifier = modifier.semantics { this.selected = selected },
        colors = ListItemDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        ),
        leadingContent = {
            if (selected) {
                Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
            } else {
                FileThumbnail(FileTypes.fromName(item.displayName).category, if (item.isImageOrVideo) item.uri else null)
            }
        },
        headlineContent = { Text(item.displayName, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
        supportingContent = {
            Column {
                Text(item.originalFolder, maxLines = 1, overflow = TextOverflow.StartEllipsis, style = MaterialTheme.typography.bodySmall)
                Text(
                    ByteFormat.format(item.size) + " · " + pluralStringResource(R.plurals.trash_days_left, daysLeft, daysLeft),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}
