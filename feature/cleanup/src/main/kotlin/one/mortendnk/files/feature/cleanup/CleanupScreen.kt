/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.cleanup

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import coil3.compose.AsyncImage
import kotlinx.serialization.Serializable
import one.mortendnk.files.core.common.ByteFormat
import one.mortendnk.files.core.data.cleanup.AppUsage
import one.mortendnk.files.core.data.cleanup.CleanupFile
import one.mortendnk.files.core.data.thumbnails.Thumbnail
import one.mortendnk.files.core.designsystem.EmptyState
import one.mortendnk.files.core.filesystem.FsPath

@Serializable
data object CleanupRoute

fun NavGraphBuilder.cleanupScreen(onOpenDrawer: () -> Unit, showDrawerButton: () -> Boolean, onOpenFile: (FsPath) -> Unit) {
    composable<CleanupRoute> { CleanupScreen(onOpenDrawer, showDrawerButton(), onOpenFile) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupScreen(onOpenDrawer: () -> Unit, showDrawerButton: Boolean, onOpenFile: (FsPath) -> Unit, viewModel: CleanupViewModel = hiltViewModel()) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val lastTrash = remember { booleanArrayOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        viewModel.onResult(lastTrash[0], r.resultCode == Activity.RESULT_OK)
    }
    val undo = stringResource(R.string.cleanup_undo)
    val res = context.resources
    LaunchedEffect(Unit) {
        viewModel.events.collect { e ->
            when (e) {
                is CleanupEvent.Launch -> {
                    lastTrash[0] = e.trash
                    launcher.launch(IntentSenderRequest.Builder(e.sender).build())
                }
                is CleanupEvent.Message -> {
                    val text = res.getQuantityString(e.res, e.count, e.count)
                    val action = if (e.res == R.plurals.cleanup_trashed) undo else null
                    if (snackbar.showSnackbar(text, action) == SnackbarResult.ActionPerformed) viewModel.undoTrash()
                }
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(stringResource(R.string.cleanup_title)) },
                    navigationIcon = {
                        if (showDrawerButton) IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, stringResource(R.string.cleanup_open_menu)) }
                    },
                    actions = {
                        if (s.scan[s.tab] == ScanState.Done) IconButton(onClick = { viewModel.scan() }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.cleanup_rescan)) }
                    },
                )
                PrimaryScrollableTabRow(selectedTabIndex = s.tab.ordinal, edgePadding = 8.dp) {
                    CleanupTab.entries.forEach { t ->
                        Tab(selected = s.tab == t, onClick = { viewModel.selectTab(t) }, text = { Text(stringResource(t.label())) })
                    }
                }
            }
        },
        bottomBar = {
            if (s.selected.isNotEmpty() && s.tab != CleanupTab.APPS && s.trashSupported) {
                BottomAppBar {
                    Text(
                        pluralStringResource(R.plurals.cleanup_selected, s.selected.size, s.selected.size, ByteFormat.format(s.selectedBytes)),
                        modifier = Modifier.weight(1f).padding(start = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = viewModel::requestDeleteForever, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                        Text(stringResource(R.string.cleanup_delete_forever))
                    }
                    Button(onClick = viewModel::moveToTrash, modifier = Modifier.padding(end = 12.dp)) { Text(stringResource(R.string.cleanup_trash)) }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val scan = s.scan[s.tab] ?: ScanState.Idle) {
                ScanState.Idle -> StartScan(s.tab, s.usageAccess, viewModel)
                is ScanState.Running -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.cleanup_scanning), style = MaterialTheme.typography.titleMedium)
                    if (scan.total > 0) {
                        LinearProgressIndicator(progress = { scan.done.toFloat() / scan.total }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
                        Text("${scan.done} / ${scan.total}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
                    }
                }
                ScanState.Done -> when (s.tab) {
                    CleanupTab.LARGE -> FileList(s.large.map { listOf(it) }, grouped = false, s.selected, viewModel::toggle, onOpenFile)
                    CleanupTab.DUPLICATES -> FileList(s.duplicates, grouped = true, s.selected, viewModel::toggle, onOpenFile)
                    CleanupTab.SIMILAR -> FileList(s.similar, grouped = true, s.selected, viewModel::toggle, onOpenFile)
                    CleanupTab.APPS -> AppList(s.apps)
                }
            }
        }
    }
    if (s.confirmDelete) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDelete,
            title = { Text(pluralStringResource(R.plurals.cleanup_delete_title, s.selected.size, s.selected.size)) },
            text = { Text(stringResource(R.string.cleanup_delete_message, ByteFormat.format(s.selectedBytes))) },
            confirmButton = {
                Button(
                    onClick = viewModel::deleteForever,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text(stringResource(R.string.cleanup_delete_forever)) }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissDelete) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

private fun CleanupTab.label() = when (this) {
    CleanupTab.LARGE -> R.string.cleanup_tab_large
    CleanupTab.DUPLICATES -> R.string.cleanup_tab_duplicates
    CleanupTab.SIMILAR -> R.string.cleanup_tab_similar
    CleanupTab.APPS -> R.string.cleanup_tab_apps
}

@Composable
private fun StartScan(tab: CleanupTab, usageAccess: Boolean, viewModel: CleanupViewModel) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Outlined.CleaningServices, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(when (tab) {
                CleanupTab.LARGE -> R.string.cleanup_intro_large
                CleanupTab.DUPLICATES -> R.string.cleanup_intro_duplicates
                CleanupTab.SIMILAR -> R.string.cleanup_intro_similar
                CleanupTab.APPS -> R.string.cleanup_intro_apps
            }),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        if (tab == CleanupTab.APPS && !usageAccess) {
            Text(stringResource(R.string.cleanup_usage_access), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 16.dp))
            OutlinedButton(onClick = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:" + context.packageName)))
                }.onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } }
            }) { Text(stringResource(R.string.cleanup_grant_usage)) }
        } else {
            FilledTonalButton(onClick = { viewModel.scan(tab) }) { Text(stringResource(R.string.cleanup_scan)) }
        }
    }
}

@Composable
private fun FileList(groups: List<List<CleanupFile>>, grouped: Boolean, selected: Set<Uri>, toggle: (Uri) -> Unit, onOpenFile: (FsPath) -> Unit) {
    if (groups.isEmpty()) {
        EmptyState(Icons.Outlined.CheckCircle, stringResource(R.string.cleanup_nothing_found))
        return
    }
    val dateFormat = remember { java.text.DateFormat.getDateInstance() }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        groups.forEachIndexed { gi, group ->
            if (grouped) item(key = "h$gi") {
                if (gi > 0) HorizontalDivider()
                Text(
                    pluralStringResource(R.plurals.cleanup_group, group.size, group.size, ByteFormat.format(group.sumOf { it.size })),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                )
            }
            items(group, key = { "$gi:${it.uri}" }) { f ->
                ListItem(
                    modifier = Modifier.clickable { onOpenFile(f.path) },
                    leadingContent = {
                        AsyncImage(
                            model = Thumbnail(f.path, f.modified, f.size), contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                        )
                    },
                    headlineContent = { Text(f.path.name, maxLines = 1) },
                    supportingContent = {
                        Text("${ByteFormat.format(f.size)} · ${dateFormat.format(java.util.Date(f.modified))}\n${f.path.parent?.path.orEmpty()}", maxLines = 2)
                    },
                    trailingContent = { Checkbox(checked = f.uri in selected, onCheckedChange = { toggle(f.uri) }) },
                )
            }
        }
    }
}

@Composable
private fun AppList(apps: List<AppUsage>) {
    val context = LocalContext.current
    if (apps.isEmpty()) {
        EmptyState(Icons.Outlined.CheckCircle, stringResource(R.string.cleanup_nothing_found))
        return
    }
    LazyColumn {
        items(apps, key = { it.packageName }) { app ->
            ListItem(
                leadingContent = {
                    app.icon?.let { Image(remember(app.packageName) { it.toBitmap(96, 96).asImageBitmap() }, null, Modifier.size(40.dp)) }
                },
                headlineContent = { Text(app.label) },
                supportingContent = {
                    val last = if (app.lastUsed > 0) DateUtils.getRelativeTimeSpanString(app.lastUsed).toString() else stringResource(R.string.cleanup_never_used)
                    Text(stringResource(R.string.cleanup_app_info, ByteFormat.format(app.sizeBytes), last))
                },
                trailingContent = {
                    // The system asks for confirmation; nothing is removed without it.
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.packageName))) }
                    }) { Text(stringResource(R.string.cleanup_uninstall)) }
                },
                modifier = Modifier.clickable {
                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.packageName))) }
                },
            )
        }
    }
}

