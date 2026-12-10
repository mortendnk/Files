/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import one.mortendnk.files.core.common.ByteFormat
import one.mortendnk.files.core.data.errors.userMessage
import one.mortendnk.files.core.data.settings.SortBy
import one.mortendnk.files.core.data.settings.ViewMode
import one.mortendnk.files.core.data.thumbnails.Thumbnail
import one.mortendnk.files.core.designsystem.EmptyState
import one.mortendnk.files.core.designsystem.FileThumbnail
import one.mortendnk.files.core.designsystem.Spacing
import one.mortendnk.files.core.filesystem.FileCategory
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileTypes
import one.mortendnk.files.core.filesystem.FsPath
import java.text.DateFormat
import java.util.Date

@Composable
fun BrowserScreen(
    onOpenDrawer: () -> Unit,
    onOpenFile: (FsPath) -> Unit,
    onOpenProperties: (FsPath) -> Unit,
    showDrawerButton: Boolean,
    viewModel: BrowserViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val dialog by viewModel.dialog.collectAsStateWithLifecycle()
    val conflict by viewModel.conflicts.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var senderPurpose by remember { mutableStateOf<SenderPurpose?>(null) }
    val senderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        senderPurpose?.let { viewModel.onIntentSenderResult(it, result.resultCode == Activity.RESULT_OK) }
        senderPurpose = null
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is BrowserEvent.Message -> scope.launch {
                    val result = snackbar.showSnackbar(
                        message = event.text.resolve(context),
                        actionLabel = if (event.undo) resources.getString(R.string.browser_undo) else null,
                        duration = if (event.undo) SnackbarDuration.Long else SnackbarDuration.Short,
                        withDismissAction = event.text is UiText.Error,
                    )
                    if (result == SnackbarResult.ActionPerformed && event.undo) viewModel.undoTrash()
                }
                is BrowserEvent.LaunchIntentSender -> {
                    senderPurpose = event.purpose
                    senderLauncher.launch(IntentSenderRequest.Builder(event.sender).build())
                }
                is BrowserEvent.StartActivity -> try {
                    context.startActivity(event.intent)
                } catch (e: ActivityNotFoundException) {
                    snackbar.showSnackbar(resources.getString(R.string.browser_no_app))
                }
                is BrowserEvent.OpenFile -> onOpenFile(event.path)
                is BrowserEvent.OpenProperties -> onOpenProperties(event.path)
                is BrowserEvent.PinShortcut -> pinShortcut(context, event.path, event.label)
            }
        }
    }

    BackHandler(enabled = state.inSelection || state.search != null || state.canGoBack) { viewModel.goBack() }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column {
                when {
                    state.inSelection -> SelectionTopBar(state, viewModel)
                    state.search != null -> SearchTopBar(state, viewModel)
                    else -> BrowserTopBar(state, viewModel, onOpenDrawer, showDrawerButton, scrollBehavior)
                }
                if (state.tabs.size > 1) TabsRow(state, viewModel)
                Breadcrumbs(state.path, state.volumeRoot, state.volumeLabel, onNavigate = viewModel::navigate)
                if (state.listing is ListingState.Loading || state.search?.running == true) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    HorizontalDivider()
                }
            }
        },
        floatingActionButton = { BrowserFab(state, viewModel) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = false,
            onRefresh = viewModel::refresh,
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            when (val listing = state.listing) {
                is ListingState.Error -> EmptyState(
                    icon = Icons.Outlined.ErrorOutline,
                    title = stringResource(R.string.browser_cannot_open),
                    message = listing.error.userMessage(context),
                    action = {
                        if (viewModel.canResolve(listing.error)) {
                            AccessProblemAction(listing.error, viewModel)
                        } else {
                            TextButton(onClick = viewModel::refresh) { Text(stringResource(R.string.browser_retry)) }
                        }
                    },
                )
                ListingState.Loading -> Unit
                is ListingState.Loaded -> {
                    val entries = state.visibleEntries
                    if (entries.isEmpty()) {
                        EmptyState(
                            icon = Icons.Outlined.FolderOff,
                            title = stringResource(
                                if (state.search?.query?.isNotBlank() == true) R.string.browser_no_results else R.string.browser_empty,
                            ),
                        )
                    } else if (state.viewMode == ViewMode.GRID) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(112.dp),
                            contentPadding = PaddingValues(Spacing.m, Spacing.m, Spacing.m, 96.dp),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                            verticalArrangement = Arrangement.spacedBy(Spacing.s),
                        ) {
                            items(entries, key = { it.path.path }) { entry ->
                                FileGridItem(entry, entry.path in state.selection, viewModel)
                            }
                        }
                    } else {
                        LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                            items(entries, key = { it.path.path }) { entry ->
                                FileListItem(entry, entry.path in state.selection, state.inSelection, viewModel)
                            }
                        }
                    }
                }
            }
        }
    }

    BrowserDialogs(dialog, state, viewModel)
    conflict?.let { ConflictDialog(it) }
}

private fun UiText.resolve(context: android.content.Context): String = when (this) {
    is UiText.Res -> context.getString(id, *args.toTypedArray())
    is UiText.Plural -> context.resources.getQuantityString(id, count, *args.toTypedArray())
    is UiText.Error -> error.userMessage(context)
}

private fun pinShortcut(context: android.content.Context, path: FsPath, label: String) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
        action = android.content.Intent.ACTION_VIEW
        putExtra(EXTRA_SHORTCUT_PATH, path.serialize())
    } ?: return
    val shortcut = ShortcutInfoCompat.Builder(context, "path:" + path.serialize().hashCode())
        .setShortLabel(label.ifEmpty { "/" })
        .setIcon(IconCompat.createWithResource(context, android.R.drawable.ic_menu_agenda))
        .setIntent(intent)
        .build()
    ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
}

/** Intent extra carrying a serialized [FsPath] from a home screen shortcut. */
const val EXTRA_SHORTCUT_PATH = "one.mortendnk.files.extra.PATH"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserTopBar(
    state: BrowserUiState,
    vm: BrowserViewModel,
    onOpenDrawer: () -> Unit,
    showDrawerButton: Boolean,
    scrollBehavior: androidx.compose.material3.TopAppBarScrollBehavior,
) {
    var sortMenu by remember { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    TopAppBar(
        scrollBehavior = scrollBehavior,
        title = {
            Text(
                if (state.path == state.volumeRoot && state.volumeLabel != null) state.volumeLabel
                else state.path.name.ifEmpty { stringResource(R.string.browser_root) },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            if (showDrawerButton) {
                IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, stringResource(R.string.browser_open_menu)) }
            }
        },
        actions = {
            IconButton(onClick = vm::openSearch) { Icon(Icons.Filled.Search, stringResource(R.string.browser_search)) }
            IconButton(onClick = vm::toggleViewMode) {
                if (state.viewMode == ViewMode.LIST) {
                    Icon(Icons.Outlined.GridView, stringResource(R.string.browser_view_grid))
                } else {
                    Icon(Icons.Outlined.ViewList, stringResource(R.string.browser_view_list))
                }
            }
            IconButton(onClick = { sortMenu = true }) { Icon(Icons.Outlined.Sort, stringResource(R.string.browser_sort)) }
            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                SortBy.entries.forEach { by ->
                    DropdownMenuItem(
                        text = { Text(stringResource(by.label())) },
                        trailingIcon = {
                            if (state.sortBy == by) Text(if (state.sortDescending) "↓" else "↑")
                        },
                        onClick = { vm.setSort(by) },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_folders_first)) },
                    leadingIcon = { Checkbox(checked = state.foldersFirst, onCheckedChange = null) },
                    onClick = { vm.setFoldersFirst(!state.foldersFirst) },
                )
            }
            IconButton(onClick = { overflow = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.browser_more)) }
            DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_show_hidden)) },
                    leadingIcon = { Checkbox(checked = state.showHidden, onCheckedChange = null) },
                    onClick = { vm.toggleHidden(); overflow = false },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(if (state.isBookmarked) R.string.browser_remove_bookmark else R.string.browser_add_bookmark)) },
                    leadingIcon = { Icon(if (state.isBookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder, null) },
                    onClick = { vm.toggleBookmark(); overflow = false },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_new_tab)) },
                    onClick = { vm.newTab(); overflow = false },
                )
                if (state.canGoForward) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_forward)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                        onClick = { vm.goForward(); overflow = false },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_select_all)) },
                    onClick = { vm.selectAll(); overflow = false },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_folder_properties)) },
                    onClick = { vm.properties(state.path); overflow = false },
                )
            }
        },
    )
}

private fun SortBy.label(): Int = when (this) {
    SortBy.NAME -> R.string.browser_sort_name
    SortBy.SIZE -> R.string.browser_sort_size
    SortBy.MODIFIED -> R.string.browser_sort_modified
    SortBy.TYPE -> R.string.browser_sort_type
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(state: BrowserUiState, vm: BrowserViewModel) {
    var overflow by remember { mutableStateOf(false) }
    val count = state.selection.size
    val selectedEntries = state.visibleEntries.filter { it.path in state.selection }
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        navigationIcon = {
            IconButton(onClick = vm::clearSelection) { Icon(Icons.Filled.Close, stringResource(R.string.browser_clear_selection)) }
        },
        title = { Text(pluralStringResource(R.plurals.browser_selected, count, count)) },
        actions = {
            IconButton(onClick = vm::copySelection) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.browser_copy)) }
            IconButton(onClick = vm::cutSelection) { Icon(Icons.Outlined.ContentCut, stringResource(R.string.browser_cut)) }
            // Both deletion actions are always directly visible, never only in the overflow menu.
            if (state.trashAvailable) {
                IconButton(onClick = { vm.deleteToTrash() }) { Icon(Icons.Outlined.Delete, stringResource(R.string.browser_delete)) }
            }
            IconButton(onClick = { vm.requestDeleteForever() }) {
                Icon(Icons.Outlined.DeleteForever, stringResource(R.string.browser_delete_forever), tint = MaterialTheme.colorScheme.error)
            }
            IconButton(onClick = { overflow = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.browser_more)) }
            DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_share)) },
                    leadingIcon = { Icon(Icons.Outlined.Share, null) },
                    onClick = { overflow = false; vm.share(state.selection.toList()) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_select_all)) },
                    leadingIcon = { Icon(Icons.Outlined.SelectAll, null) },
                    onClick = { overflow = false; vm.selectAll() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_invert_selection)) },
                    onClick = { overflow = false; vm.invertSelection() },
                )
                if (count == 1) {
                    val entry = selectedEntries.firstOrNull()
                    if (entry != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.browser_rename)) },
                            onClick = { overflow = false; vm.showDialog(BrowserDialog.Rename(entry)) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.browser_properties)) },
                            onClick = { overflow = false; vm.properties(entry.path) },
                        )
                    }
                } else if (selectedEntries.size > 1) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_batch_rename)) },
                        onClick = { overflow = false; vm.showDialog(BrowserDialog.BatchRename(selectedEntries)) },
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchTopBar(state: BrowserUiState, vm: BrowserViewModel) {
    val search = state.search ?: return
    Column(Modifier.fillMaxWidth()) {
        TopAppBar(
            navigationIcon = {
                IconButton(onClick = vm::closeSearch) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.browser_close_search)) }
            },
            title = {
                TextField(
                    value = search.query,
                    onValueChange = { vm.setSearch(it, search.recursive) },
                    placeholder = { Text(stringResource(R.string.browser_search_hint, state.path.name.ifEmpty { "/" })) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
        Row(Modifier.padding(horizontal = Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            FilterChip(
                selected = !search.recursive,
                onClick = { vm.setSearch(search.query, false) },
                label = { Text(stringResource(R.string.browser_search_here)) },
            )
            FilterChip(
                selected = search.recursive,
                onClick = { vm.setSearch(search.query, true) },
                label = { Text(stringResource(R.string.browser_search_subfolders)) },
            )
        }
    }
}

@Composable
private fun TabsRow(state: BrowserUiState, vm: BrowserViewModel) {
    PrimaryScrollableTabRow(selectedTabIndex = state.activeTab, edgePadding = Spacing.s) {
        state.tabs.forEachIndexed { index, tab ->
            Tab(
                selected = index == state.activeTab,
                onClick = { vm.selectTab(index) },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tab.path.name.ifEmpty { "/" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(Spacing.xs))
                        IconButton(onClick = { vm.closeTab(index) }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.Close, stringResource(R.string.browser_close_tab), Modifier.size(16.dp))
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun Breadcrumbs(path: FsPath, volumeRoot: FsPath?, volumeLabel: String?, onNavigate: (FsPath) -> Unit) {
    // Inside a storage volume the crumbs start at the volume ("Internal storage > Download"),
    // elsewhere at the file system root.
    val crumbs = remember(path, volumeRoot) {
        generateSequence(path) { p -> if (p == volumeRoot) null else p.parent }.toList().reversed()
    }
    val listState = rememberLazyListState()
    LaunchedEffect(crumbs.size) { listState.scrollToItem(maxOf(0, crumbs.size - 1)) }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        itemsIndexed(crumbs) { index, crumb ->
            if (index > 0) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp))
            }
            TextButton(onClick = { onNavigate(crumb) }, contentPadding = PaddingValues(horizontal = Spacing.s)) {
                Text(
                    if (crumb == volumeRoot && volumeLabel != null) volumeLabel else crumb.name.ifEmpty { "/" },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (index == crumbs.lastIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BrowserFab(state: BrowserUiState, vm: BrowserViewModel) {
    if (state.inSelection) return
    if (state.clipboardCount > 0) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            SmallFloatingActionButton(onClick = vm::clearClipboard) {
                Icon(Icons.Filled.Close, stringResource(R.string.browser_clear_clipboard))
            }
            ExtendedFloatingActionButton(
                onClick = vm::paste,
                icon = { Icon(Icons.Filled.ContentPaste, null) },
                text = {
                    Text(
                        pluralStringResource(
                            if (state.clipboardIsCut) R.plurals.browser_move_here else R.plurals.browser_paste_here,
                            state.clipboardCount, state.clipboardCount,
                        ),
                    )
                },
            )
        }
        return
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        AnimatedVisibility(expanded) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                ExtendedFloatingActionButton(
                    onClick = { expanded = false; vm.showDialog(BrowserDialog.CreateFile) },
                    icon = { Icon(Icons.Filled.NoteAdd, null) },
                    text = { Text(stringResource(R.string.browser_new_file)) },
                )
                ExtendedFloatingActionButton(
                    onClick = { expanded = false; vm.showDialog(BrowserDialog.CreateFolder) },
                    icon = { Icon(Icons.Filled.CreateNewFolder, null) },
                    text = { Text(stringResource(R.string.browser_new_folder)) },
                )
            }
        }
        FloatingActionButton(onClick = { expanded = !expanded }) {
            Icon(if (expanded) Icons.Filled.Close else Icons.Filled.Add, stringResource(R.string.browser_create))
        }
    }
}

internal fun FileEntry.category(): FileCategory =
    if (isDirectory) FileCategory.FOLDER else FileTypes.fromName(name).category

internal fun FileEntry.thumbnailModel(): Any? {
    val c = category()
    return when (c) {
        FileCategory.IMAGE, FileCategory.RAW_IMAGE, FileCategory.VIDEO, FileCategory.AUDIO, FileCategory.PDF,
        FileCategory.APK, FileCategory.EBOOK -> Thumbnail(path, lastModified, size)
        else -> null
    }
}

@Composable
internal fun FileEntry.details(): String {
    val date = remember(lastModified) {
        if (lastModified > 0) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(lastModified)) else ""
    }
    return if (isDirectory) date else listOf(ByteFormat.format(size), date).filter { it.isNotEmpty() }.joinToString(" · ")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileListItem(entry: FileEntry, selected: Boolean, selectionMode: Boolean, vm: BrowserViewModel) {
    val selectedLabel = stringResource(R.string.browser_selected_state)
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected; if (selected) contentDescription = "${entry.name}, $selectedLabel" }
            .combinedClickable(
                onClick = { vm.open(entry) },
                onLongClick = { vm.toggleSelection(entry) },
                onLongClickLabel = stringResource(R.string.browser_select),
            ),
    ) {
        Row(
            Modifier.padding(start = Spacing.l, end = Spacing.xs, top = Spacing.s, bottom = Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box44(entry, selected)
            Column(Modifier.weight(1f).padding(horizontal = Spacing.l)) {
                Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    entry.details(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (!selectionMode) {
                IconButton(onClick = { vm.showDialog(BrowserDialog.Actions(entry)) }) {
                    Icon(Icons.Filled.MoreVert, stringResource(R.string.browser_actions_for, entry.name))
                }
            }
        }
    }
}

@Composable
private fun Box44(entry: FileEntry, selected: Boolean) {
    if (selected) {
        Icon(
            Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(44.dp),
        )
    } else {
        FileThumbnail(entry.category(), entry.thumbnailModel())
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridItem(entry: FileEntry, selected: Boolean, vm: BrowserViewModel) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .semantics { this.selected = selected }
            .combinedClickable(
                onClick = { vm.open(entry) },
                onLongClick = { vm.toggleSelection(entry) },
            ),
    ) {
        Column(Modifier.padding(Spacing.s), horizontalAlignment = Alignment.CenterHorizontally) {
            if (selected) {
                Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(96.dp))
            } else {
                FileThumbnail(entry.category(), entry.thumbnailModel(), size = 96.dp)
            }
            Spacer(Modifier.size(Spacing.s))
            Text(
                entry.name,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}
