/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.browser

import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Trace
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mortendnk.files.core.data.bookmarks.BookmarkRepository
import one.mortendnk.files.core.data.clipboard.FileClipboard
import one.mortendnk.files.core.data.connections.AccessResolver
import one.mortendnk.files.core.data.connections.ConnectionRepository
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.data.jobs.FileJobManager
import one.mortendnk.files.core.data.jobs.JobKind
import one.mortendnk.files.core.data.jobs.JobStatus
import one.mortendnk.files.core.data.settings.AppSettings
import one.mortendnk.files.core.data.settings.SettingsRepository
import one.mortendnk.files.core.data.settings.SortBy
import one.mortendnk.files.core.data.settings.ViewMode
import one.mortendnk.files.core.data.sharing.FileSharing
import one.mortendnk.files.core.data.storage.StorageRepository
import one.mortendnk.files.core.data.trash.TrashPreparation
import one.mortendnk.files.core.data.trash.TrashRepository
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileCategory
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileOperations
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FileTypes
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.PathSafety
import javax.inject.Inject

private const val TRACE_LIST = "Browser.list"

sealed interface BrowserDialog {
    data object CreateFolder : BrowserDialog
    data object CreateFile : BrowserDialog
    data class Rename(val entry: FileEntry) : BrowserDialog
    data class BatchRename(val entries: List<FileEntry>) : BrowserDialog
    /** Permanent deletion; [totalBytes] is null while it is still being computed. */
    data class ConfirmDeleteForever(val paths: List<FsPath>, val itemCount: Int, val totalBytes: Long?) : BrowserDialog
    /** Some files could not be put in the trash; offer to delete those permanently. */
    data class TrashFallback(val paths: List<FsPath>) : BrowserDialog
    data class Actions(val entry: FileEntry) : BrowserDialog
}

sealed interface BrowserEvent {
    data class Message(val text: UiText, val undo: Boolean = false) : BrowserEvent
    data class LaunchIntentSender(val sender: IntentSender, val purpose: SenderPurpose) : BrowserEvent
    data class StartActivity(val intent: Intent) : BrowserEvent
    data class OpenFile(val path: FsPath) : BrowserEvent
    data class OpenProperties(val path: FsPath) : BrowserEvent
    data class PinShortcut(val path: FsPath, val label: String) : BrowserEvent
}

enum class SenderPurpose { TRASH, UNTRASH }

/** Text resolved in the UI layer, so the view model stays free of Context. */
sealed interface UiText {
    data class Res(val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Plural(val id: Int, val count: Int, val args: List<Any> = listOf(count)) : UiText
    data class Error(val error: FsException) : UiText
}

@HiltViewModel
class BrowserViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val registry: FileSystemRegistry,
    private val operations: FileOperations,
    private val jobs: FileJobManager,
    private val clipboard: FileClipboard,
    private val settingsRepository: SettingsRepository,
    private val bookmarks: BookmarkRepository,
    private val storage: StorageRepository,
    private val trash: TrashRepository,
    private val sharing: FileSharing,
    private val access: AccessResolver,
    private val connections: ConnectionRepository,
) : ViewModel() {

    /** First breadcrumb and title for the top of each file system: volume, connection or archive name. */
    private suspend fun rootLabel(path: FsPath): Pair<FsPath?, String?> = when (val fs = path.fs) {
        FileSystemId.Local -> storage.volumeOf(path).let { it?.root to it?.description }
        is FileSystemId.Remote -> FsPath(fs, "/") to connections.get(fs.connectionId)?.name
        is FileSystemId.Archive -> FsPath(fs, "/") to fs.archiveFile.name
        is FileSystemId.Document -> FsPath(fs, "/") to
            android.net.Uri.decode(fs.treeUri.substringAfterLast('/')).substringAfterLast(':').substringAfterLast('/').ifEmpty { null }
        else -> null to null
    }

    private val route = savedStateHandle.toRoute<BrowserRoute>()
    private val initialPath: FsPath = route.path?.let { runCatching { FsPath.parse(it) }.getOrNull() } ?: storage.primaryRoot

    private var nextTabId = 1L
    private val _state = MutableStateFlow(BrowserUiState(tabs = listOf(Tab(0, History(current = initialPath))), activeTab = 0))
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    private val _dialog = MutableStateFlow<BrowserDialog?>(null)
    val dialog: StateFlow<BrowserDialog?> = _dialog.asStateFlow()

    private val _events = Channel<BrowserEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val conflicts = jobs.conflicts

    private var settings = AppSettings()
    private var rawEntries: List<FileEntry> = emptyList()
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var bookmarkJob: Job? = null
    private var pendingTrash: TrashPreparation? = null
    private var lastTrashedUris: List<Uri> = emptyList()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { s ->
                settings = s
                _state.update {
                    it.copy(
                        sortBy = s.sortBy, sortDescending = s.sortDescending, foldersFirst = s.foldersFirst,
                        showHidden = s.showHidden, viewMode = s.viewMode,
                    )
                }
                publishEntries()
                updateTrashAvailability()
            }
        }
        viewModelScope.launch {
            clipboard.content.collect { c ->
                _state.update { it.copy(clipboardCount = c?.paths?.size ?: 0, clipboardIsCut = c?.cut == true) }
            }
        }
        viewModelScope.launch {
            jobs.finished.collect { job ->
                val status = job.status
                when (status) {
                    is JobStatus.Finished -> {
                        val failures = status.result.failures
                        if (failures.isNotEmpty()) {
                            send(BrowserEvent.Message(UiText.Error(failures.first().second)))
                        } else {
                            val n = status.result.succeeded
                            val msg = when (job.kind) {
                                JobKind.COPY -> UiText.Plural(R.plurals.browser_copied, n)
                                JobKind.MOVE -> UiText.Plural(R.plurals.browser_moved, n)
                                JobKind.DELETE -> UiText.Plural(R.plurals.browser_deleted, n)
                                else -> null
                            }
                            msg?.let { send(BrowserEvent.Message(it)) }
                        }
                    }
                    is JobStatus.Failed -> send(BrowserEvent.Message(UiText.Error(status.error)))
                    JobStatus.Cancelled -> send(BrowserEvent.Message(UiText.Res(R.string.browser_cancelled)))
                    JobStatus.Running -> Unit
                }
                jobs.dismissFinished()
                refresh()
            }
        }
        load()
    }

    // --- navigation -----------------------------------------------------------------------

    fun navigate(path: FsPath) {
        updateTab { it.copy(history = it.history.navigate(path)) }
        onPathChanged()
    }

    fun goBack(): Boolean {
        if (_state.value.inSelection) {
            clearSelection(); return true
        }
        if (_state.value.search != null) {
            closeSearch(); return true
        }
        val back = _state.value.tab.history.goBack() ?: return false
        updateTab { it.copy(history = back) }
        onPathChanged()
        return true
    }

    fun goForward() {
        val fwd = _state.value.tab.history.goForward() ?: return
        updateTab { it.copy(history = fwd) }
        onPathChanged()
    }

    fun goUp() {
        _state.value.path.parent?.let { navigate(it) }
    }

    fun newTab() {
        val tab = Tab(nextTabId++, History(current = _state.value.path))
        _state.update { it.copy(tabs = it.tabs + tab, activeTab = it.tabs.size) }
        onPathChanged()
    }

    fun selectTab(index: Int) {
        if (index == _state.value.activeTab) return
        _state.update { it.copy(activeTab = index) }
        onPathChanged()
    }

    fun closeTab(index: Int) {
        val s = _state.value
        if (s.tabs.size <= 1) return
        val tabs = s.tabs.toMutableList().apply { removeAt(index) }
        val active = when {
            index < s.activeTab -> s.activeTab - 1
            index == s.activeTab -> index.coerceAtMost(tabs.lastIndex)
            else -> s.activeTab
        }
        _state.update { it.copy(tabs = tabs, activeTab = active) }
        onPathChanged()
    }

    private fun updateTab(transform: (Tab) -> Tab) = _state.update { s ->
        s.copy(tabs = s.tabs.mapIndexed { i, t -> if (i == s.activeTab) transform(t) else t })
    }

    private fun onPathChanged() {
        _state.update { it.copy(selection = emptySet(), search = null) }
        searchJob?.cancel()
        load()
    }

    fun refresh() = load(showLoading = false)

    fun canResolve(error: FsException) = access.isResolvable(error)

    /** The user reviewed the fingerprint and chose to trust it. */
    fun trustAndRetry(error: FsException) {
        val fs = _state.value.path.fs
        viewModelScope.launch {
            access.trust(fs, error)
            load()
        }
    }

    fun submitArchivePassword(password: String) {
        val fs = _state.value.path.fs
        viewModelScope.launch {
            access.archivePassword(fs, password)
            load()
        }
    }

    private fun load(showLoading: Boolean = true) {
        val path = _state.value.path
        loadJob?.cancel()
        bookmarkJob?.cancel()
        bookmarkJob = viewModelScope.launch {
            bookmarks.isBookmarked(path).collect { b -> _state.update { it.copy(isBookmarked = b) } }
        }
        updateTrashAvailability()
        _state.update {
            it.copy(
                canGoBack = it.tab.history.back.isNotEmpty(),
                canGoForward = it.tab.history.forward.isNotEmpty(),
                listing = if (showLoading) ListingState.Loading else it.listing,
            )
        }
        loadJob = viewModelScope.launch {
            val (rootOfFs, label) = rootLabel(path)
            _state.update { it.copy(volumeRoot = rootOfFs, volumeLabel = label) }
            // "Browser.list": listing until the sorted entries are published (start-up and
            // large-folder benchmarks in :baselineprofile measure this section).
            val cookie = traceCookie++
            if (Build.VERSION.SDK_INT >= 29) Trace.beginAsyncSection(TRACE_LIST, cookie)
            try {
                val fs = registry.get(path.fs)
                rawEntries = fs.list(path.path)
                publishEntries().join()
            } catch (e: FsException) {
                rawEntries = emptyList()
                _state.update { it.copy(listing = ListingState.Error(e)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // A provider bug must show as an error, never as an empty folder.
                rawEntries = emptyList()
                _state.update { it.copy(listing = ListingState.Error(FsException.Generic(e.message ?: e.javaClass.simpleName, e))) }
            } finally {
                if (Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection(TRACE_LIST, cookie)
            }
        }
    }

    private var publishJob: Job? = null
    private var traceCookie = 0

    /** Filters and sorts off the main thread: a folder can hold tens of thousands of entries. */
    private fun publishEntries(): Job {
        publishJob?.cancel()
        val raw = rawEntries
        val s = settings
        return viewModelScope.launch {
            if (_state.value.listing is ListingState.Error && raw.isEmpty()) return@launch
            val visible = withContext(Dispatchers.Default) {
                EntrySorting.sort(EntrySorting.filterHidden(raw, s.showHidden), s.sortBy, s.sortDescending, s.foldersFirst)
            }
            _state.update { st ->
                val paths = if (st.selection.isEmpty()) emptySet() else visible.mapTo(HashSet()) { it.path }
                st.copy(
                    listing = ListingState.Loaded(visible),
                    selection = st.selection.filterTo(HashSet()) { it in paths },
                )
            }
        }.also { publishJob = it }
    }

    private fun updateTrashAvailability() {
        val path = _state.value.path
        _state.update { it.copy(trashAvailable = settings.useTrash && trash.canTrash(path)) }
    }

    // --- opening ----------------------------------------------------------------------------

    fun open(entry: FileEntry) {
        if (_state.value.inSelection) {
            toggleSelection(entry); return
        }
        when {
            entry.isDirectory -> navigate(entry.path)
            FileTypes.fromName(entry.name).category == FileCategory.ARCHIVE ->
                navigate(FsPath(FileSystemId.Archive(entry.path), "/"))
            else -> send(BrowserEvent.OpenFile(entry.path))
        }
    }

    fun openWith(entry: FileEntry) {
        sharing.openWithIntent(entry.path)?.let { send(BrowserEvent.StartActivity(it)) }
            ?: send(BrowserEvent.Message(UiText.Res(R.string.browser_cannot_share)))
    }

    fun share(paths: List<FsPath>) {
        val files = paths.filter { p -> rawEntries.firstOrNull { it.path == p }?.isDirectory != true }
        if (files.isEmpty()) {
            send(BrowserEvent.Message(UiText.Res(R.string.browser_cannot_share_folders))); return
        }
        sharing.shareIntent(files)?.let { send(BrowserEvent.StartActivity(it)) }
            ?: send(BrowserEvent.Message(UiText.Res(R.string.browser_cannot_share)))
        clearSelection()
    }

    fun properties(path: FsPath) = send(BrowserEvent.OpenProperties(path))

    fun pinShortcut(entry: FileEntry) = send(BrowserEvent.PinShortcut(entry.path, entry.name))

    fun toggleBookmark() = viewModelScope.launch {
        val path = _state.value.path
        if (_state.value.isBookmarked) bookmarks.remove(path) else bookmarks.add(path)
    }

    // --- selection --------------------------------------------------------------------------

    fun toggleSelection(entry: FileEntry) = _state.update {
        val sel = it.selection.toMutableSet()
        if (!sel.remove(entry.path)) sel += entry.path
        it.copy(selection = sel)
    }

    fun selectAll() = _state.update { s -> s.copy(selection = s.visibleEntries.mapTo(HashSet()) { it.path }) }

    fun invertSelection() = _state.update { s ->
        s.copy(selection = s.visibleEntries.map { it.path }.filterTo(HashSet()) { it !in s.selection })
    }

    fun clearSelection() = _state.update { it.copy(selection = emptySet()) }

    private fun selectedPaths(): List<FsPath> = _state.value.selection.toList()

    // --- view options -----------------------------------------------------------------------

    fun setSort(by: SortBy) = viewModelScope.launch {
        val desc = if (by == settings.sortBy) !settings.sortDescending else by != SortBy.NAME && by != SortBy.TYPE
        settingsRepository.setSort(by, desc)
    }

    fun setFoldersFirst(value: Boolean) = viewModelScope.launch { settingsRepository.setFoldersFirst(value) }

    fun toggleHidden() = viewModelScope.launch { settingsRepository.setShowHidden(!settings.showHidden) }

    fun toggleViewMode() = viewModelScope.launch {
        settingsRepository.setViewMode(if (settings.viewMode == ViewMode.LIST) ViewMode.GRID else ViewMode.LIST)
    }

    // --- search -----------------------------------------------------------------------------

    fun openSearch() = _state.update { it.copy(search = SearchState()) }

    fun closeSearch() {
        searchJob?.cancel()
        _state.update { it.copy(search = null) }
    }

    fun setSearch(query: String, recursive: Boolean) {
        _state.update { it.copy(search = SearchState(query, recursive, running = recursive && query.isNotBlank())) }
        searchJob?.cancel()
        if (!recursive || query.isBlank()) return
        val root = _state.value.path
        searchJob = viewModelScope.launch {
            val fs = registry.get(root.fs)
            val results = ArrayList<FileEntry>()
            suspend fun walk(dir: FsPath, depth: Int) {
                if (depth > 32) return
                val children = runCatching { fs.list(dir.path) }.getOrElse { return }
                for (child in children) {
                    currentCoroutineContext().ensureActive()
                    if (!settings.showHidden && child.isHidden) continue
                    if (child.name.contains(query, ignoreCase = true)) {
                        results += child
                        if (results.size % 50 == 0) {
                            _state.update { it.copy(search = it.search?.copy(results = results.toList())) }
                        }
                    }
                    if (child.type == EntryType.DIRECTORY) walk(child.path, depth + 1)
                }
            }
            walk(root, 0)
            _state.update { it.copy(search = it.search?.copy(results = results.toList(), running = false)) }
        }
    }

    // --- dialogs ----------------------------------------------------------------------------

    fun showDialog(dialog: BrowserDialog?) { _dialog.value = dialog }

    fun dismissDialog() { _dialog.value = null }

    fun createFolder(name: String) = runFsAction {
        operations.createDirectory(_state.value.path, name.trim())
        refresh()
    }

    fun createFile(name: String) = runFsAction {
        operations.createFile(_state.value.path, name.trim())
        refresh()
    }

    fun rename(entry: FileEntry, newName: String) = runFsAction {
        operations.rename(entry.path, newName.trim())
        clearSelection()
        refresh()
    }

    /** Renames all [entries] with [newNames] (same order). Validated up front; stops at the first error. */
    fun batchRename(entries: List<FileEntry>, newNames: List<String>) = runFsAction {
        require(entries.size == newNames.size)
        val names = newNames.map { it.trim() }
        names.forEach { PathSafety.requireValidName(it) }
        if (names.toSet().size != names.size) throw FsException.AlreadyExists(names.groupBy { it }.filter { it.value.size > 1 }.keys.first())
        // Two passes via temporary names so that swaps (a->b, b->a) work.
        val temps = entries.map { e -> operations.rename(e.path, FileOperations.tempName(e.name)) }
        temps.zip(names).forEach { (t, n) -> operations.rename(t, n) }
        clearSelection()
        refresh()
    }

    private fun runFsAction(block: suspend () -> Unit) {
        _dialog.value = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: FsException) {
                send(BrowserEvent.Message(UiText.Error(e)))
                refresh()
            }
        }
    }

    // --- clipboard --------------------------------------------------------------------------

    fun copySelection() {
        clipboard.copy(selectedPaths())
        send(BrowserEvent.Message(UiText.Plural(R.plurals.browser_copied_to_clipboard, selectedPaths().size)))
        clearSelection()
    }

    fun cutSelection() {
        clipboard.cut(selectedPaths())
        send(BrowserEvent.Message(UiText.Plural(R.plurals.browser_cut_to_clipboard, selectedPaths().size)))
        clearSelection()
    }

    fun paste() {
        val content = clipboard.content.value ?: return
        val target = _state.value.path
        if (content.cut) {
            jobs.move(content.paths, target)
            clipboard.clear()
        } else {
            jobs.copy(content.paths, target)
        }
    }

    fun clearClipboard() = clipboard.clear()

    fun copyTo(paths: List<FsPath>, target: FsPath, move: Boolean) {
        if (move) jobs.move(paths, target) else jobs.copy(paths, target)
        clearSelection()
    }

    // --- deletion ---------------------------------------------------------------------------

    /** "Delete": to the system trash, no confirmation, undo via snackbar. */
    fun deleteToTrash(paths: List<FsPath> = selectedPaths()) {
        if (paths.isEmpty()) return
        if (!_state.value.trashAvailable || android.os.Build.VERSION.SDK_INT < 30) {
            // Never delete permanently without asking when trash is not possible here.
            requestDeleteForever(paths); return
        }
        _dialog.value = null
        clearSelection()
        viewModelScope.launch {
            val prep = try {
                trash.prepare(paths)
            } catch (e: FsException) {
                send(BrowserEvent.Message(UiText.Error(e))); return@launch
            }
            pendingTrash = prep
            if (prep.uris.isNotEmpty()) {
                val sender = trash.setTrashed(prep.uris, trashed = true)
                if (sender != null) send(BrowserEvent.LaunchIntentSender(sender, SenderPurpose.TRASH)) else onIntentSenderResult(SenderPurpose.TRASH, ok = true)
            } else if (prep.unresolved.isNotEmpty()) {
                _dialog.value = BrowserDialog.TrashFallback(prep.unresolved)
            } else {
                // Only empty folders were selected.
                trash.removeEmptyFolders(prep.folders)
                refresh()
            }
        }
    }

    fun onIntentSenderResult(purpose: SenderPurpose, ok: Boolean) {
        when (purpose) {
            SenderPurpose.TRASH -> {
                val prep = pendingTrash ?: return
                pendingTrash = null
                viewModelScope.launch {
                    if (ok) {
                        trash.removeEmptyFolders(prep.folders)
                        lastTrashedUris = prep.uris
                        send(BrowserEvent.Message(UiText.Plural(R.plurals.browser_moved_to_trash, prep.uris.size), undo = true))
                    }
                    if (prep.unresolved.isNotEmpty()) _dialog.value = BrowserDialog.TrashFallback(prep.unresolved)
                    refresh()
                }
            }
            SenderPurpose.UNTRASH -> {
                if (ok) send(BrowserEvent.Message(UiText.Plural(R.plurals.browser_restored, lastTrashedUris.size)))
                lastTrashedUris = emptyList()
                refresh()
            }
        }
    }

    fun undoTrash() {
        val uris = lastTrashedUris
        if (uris.isEmpty() || android.os.Build.VERSION.SDK_INT < 30) return
        viewModelScope.launch {
            val sender = trash.setTrashed(uris, trashed = false)
            if (sender != null) send(BrowserEvent.LaunchIntentSender(sender, SenderPurpose.UNTRASH)) else onIntentSenderResult(SenderPurpose.UNTRASH, ok = true)
        }
    }

    /** "Delete permanently": always asks, showing count and total size. */
    fun requestDeleteForever(paths: List<FsPath> = selectedPaths()) {
        if (paths.isEmpty()) return
        _dialog.value = BrowserDialog.ConfirmDeleteForever(paths, paths.size, null)
        viewModelScope.launch {
            var items = 0
            var bytes = 0L
            for (p in paths) {
                val fs = runCatching { registry.get(p.fs) }.getOrNull() ?: continue
                suspend fun walk(path: FsPath) {
                    val e = runCatching { fs.stat(path.path, followLinks = false) }.getOrNull() ?: return
                    items++
                    if (e.type == EntryType.DIRECTORY) {
                        runCatching { fs.list(path.path) }.getOrNull()?.forEach { walk(it.path) }
                    } else {
                        bytes += e.size
                    }
                }
                walk(p)
            }
            _dialog.update { d ->
                if (d is BrowserDialog.ConfirmDeleteForever && d.paths == paths) d.copy(itemCount = items, totalBytes = bytes) else d
            }
        }
    }

    fun confirmDeleteForever(paths: List<FsPath>) {
        _dialog.value = null
        clearSelection()
        jobs.deletePermanently(paths)
    }

    private fun send(event: BrowserEvent) {
        _events.trySend(event)
    }
}
