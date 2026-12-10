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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.graphics.vector.ImageVector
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

fun NavGraphBuilder.cleanupScreen(
    onOpenDrawer: () -> Unit,
    showDrawerButton: () -> Boolean,
    onOpenFile: (FsPath) -> Unit,
    onOpenFolder: (FsPath) -> Unit,
) {
    composable<CleanupRoute> { CleanupScreen(onOpenDrawer, showDrawerButton(), onOpenFile, onOpenFolder) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupScreen(
    onOpenDrawer: () -> Unit,
    showDrawerButton: Boolean,
    onOpenFile: (FsPath) -> Unit,
    onOpenFolder: (FsPath) -> Unit,
    viewModel: CleanupViewModel = hiltViewModel(),
) {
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
    val fileTab = s.tab == CleanupTab.LARGE || s.tab == CleanupTab.DUPLICATES || s.tab == CleanupTab.SIMILAR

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
            val selected = s.selectedFiles
            if (fileTab && selected.isNotEmpty() && s.trashSupported) {
                BottomAppBar {
                    Text(
                        pluralStringResource(R.plurals.cleanup_selected, selected.size, selected.size, ByteFormat.format(s.selectedBytes)),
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
            if (s.tab == CleanupTab.OVERVIEW) {
                Overview(s, viewModel)
                return@Box
            }
            when (val scan = s.scan[s.tab] ?: ScanState.Idle) {
                ScanState.Idle -> StartScan(s.tab, s.usageAccess, viewModel)
                is ScanState.Running -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.cleanup_scanning), style = MaterialTheme.typography.titleMedium)
                    ScanProgressBar(scan)
                    OutlinedButton(onClick = { viewModel.cancelScan() }, modifier = Modifier.padding(top = 16.dp)) {
                        Text(stringResource(R.string.cleanup_cancel))
                    }
                }
                ScanState.Done -> when (s.tab) {
                    CleanupTab.LARGE -> Column {
                        TypeFilters(s.largeFilter, viewModel::setLargeFilter)
                        // Large files: tapping shows the file in its folder.
                        FileList(s.visibleLarge.map { listOf(it) }, grouped = false, s.selected, viewModel::toggle) { f ->
                            f.path.parent?.let(onOpenFolder)
                        }
                    }
                    CleanupTab.DUPLICATES -> FileList(s.duplicates, grouped = true, s.selected, viewModel::toggle) { onOpenFile(it.path) }
                    CleanupTab.SIMILAR -> FileList(s.similar, grouped = true, s.selected, viewModel::toggle) { onOpenFile(it.path) }
                    CleanupTab.APPS -> AppList(s.apps)
                    CleanupTab.OVERVIEW -> Unit
                }
            }
        }
    }
    if (s.confirmDelete) {
        val n = s.selectedFiles.size
        AlertDialog(
            onDismissRequest = viewModel::dismissDelete,
            title = { Text(pluralStringResource(R.plurals.cleanup_delete_title, n, n)) },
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
    CleanupTab.OVERVIEW -> R.string.cleanup_tab_overview
    CleanupTab.LARGE -> R.string.cleanup_tab_large
    CleanupTab.DUPLICATES -> R.string.cleanup_tab_duplicates
    CleanupTab.SIMILAR -> R.string.cleanup_tab_similar
    CleanupTab.APPS -> R.string.cleanup_tab_apps
}

private fun CleanupTab.icon(): ImageVector = when (this) {
    CleanupTab.LARGE -> Icons.Outlined.Storage
    CleanupTab.DUPLICATES -> Icons.Outlined.ContentCopy
    CleanupTab.SIMILAR -> Icons.Outlined.PhotoLibrary
    CleanupTab.APPS -> Icons.Outlined.Apps
    CleanupTab.OVERVIEW -> Icons.Outlined.CleaningServices
}

@Composable
private fun ScanProgressBar(scan: ScanState.Running) {
    if (scan.total > 0) {
        LinearProgressIndicator(progress = { scan.done.toFloat() / scan.total }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
        Text("${scan.done} / ${scan.total}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
    }
}

/** One card per category with what it could free as a big number. */
@Composable
private fun Overview(s: CleanupState, viewModel: CleanupViewModel) {
    val running = ScanTabs.any { s.scan[it] is ScanState.Running }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.cleanup_overview_intro), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                if (running) {
                    OutlinedButton(onClick = { viewModel.cancelScan(CleanupTab.OVERVIEW) }) { Text(stringResource(R.string.cleanup_cancel)) }
                } else {
                    FilledTonalButton(onClick = viewModel::scanAll) { Text(stringResource(R.string.cleanup_scan_all)) }
                }
            }
        }
        items(ScanTabs) { tab ->
            val scan = s.scan[tab] ?: ScanState.Idle
            ElevatedCard(onClick = { viewModel.selectTab(tab) }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(tab.icon(), null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(tab.label()), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp))
                    }
                    when (scan) {
                        ScanState.Idle -> Text(
                            stringResource(if (tab == CleanupTab.APPS && !s.usageAccess) R.string.cleanup_usage_access_short else R.string.cleanup_not_scanned),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        is ScanState.Running -> ScanProgressBar(scan)
                        ScanState.Done -> {
                            Text(ByteFormat.format(s.savings(tab)), style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(top = 12.dp))
                            val n = s.count(tab)
                            Text(
                                pluralStringResource(tab.countText(), n, n),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun CleanupTab.countText() = when (this) {
    CleanupTab.LARGE -> R.plurals.cleanup_count_files
    CleanupTab.APPS -> R.plurals.cleanup_count_apps
    else -> R.plurals.cleanup_count_groups
}

@Composable
private fun TypeFilters(current: TypeFilter, onChange: (TypeFilter) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TypeFilter.entries.forEach { f ->
            FilterChip(selected = f == current, onClick = { onChange(f) }, label = { Text(stringResource(f.label())) })
        }
    }
}

private fun TypeFilter.label() = when (this) {
    TypeFilter.ALL -> R.string.cleanup_filter_all
    TypeFilter.IMAGES -> R.string.cleanup_filter_images
    TypeFilter.VIDEOS -> R.string.cleanup_filter_videos
    TypeFilter.AUDIO -> R.string.cleanup_filter_audio
    TypeFilter.DOCUMENTS -> R.string.cleanup_filter_documents
    TypeFilter.ARCHIVES -> R.string.cleanup_filter_archives
    TypeFilter.OTHER -> R.string.cleanup_filter_other
}

@Composable
private fun StartScan(tab: CleanupTab, usageAccess: Boolean, viewModel: CleanupViewModel) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(tab.icon(), null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(when (tab) {
                CleanupTab.DUPLICATES -> R.string.cleanup_intro_duplicates
                CleanupTab.SIMILAR -> R.string.cleanup_intro_similar
                CleanupTab.APPS -> R.string.cleanup_intro_apps
                else -> R.string.cleanup_intro_large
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
private fun FileList(
    groups: List<List<CleanupFile>>,
    grouped: Boolean,
    selected: Set<Uri>,
    toggle: (Uri) -> Unit,
    onClick: (CleanupFile) -> Unit,
) {
    if (groups.isEmpty()) {
        EmptyState(Icons.Outlined.CheckCircle, stringResource(R.string.cleanup_nothing_found))
        return
    }
    val dateFormat = remember { java.text.DateFormat.getDateInstance() }
    val keep = stringResource(R.string.cleanup_keep)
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
                val first = grouped && f === group.first()
                val resolution = if (f.width > 0 && f.height > 0) " · ${f.width}×${f.height}" else ""
                ListItem(
                    modifier = Modifier.clickable { onClick(f) },
                    leadingContent = {
                        AsyncImage(
                            model = Thumbnail(f.path, f.modified, f.size), contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                        )
                    },
                    overlineContent = if (first) ({ Text(keep, color = MaterialTheme.colorScheme.primary) }) else null,
                    headlineContent = { Text(f.path.name, maxLines = 1) },
                    supportingContent = {
                        Text(
                            "${ByteFormat.format(f.size)}$resolution · ${dateFormat.format(java.util.Date(f.modified))}\n${f.path.parent?.path.orEmpty()}",
                            maxLines = 2,
                        )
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
                    // Usage history only goes back to when the system started recording, so "never" would be a guess.
                    val last = if (app.lastUsed > 0) stringResource(R.string.cleanup_last_used, DateUtils.getRelativeTimeSpanString(app.lastUsed)) else stringResource(R.string.cleanup_never_used)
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
