/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.cleanup

import android.content.IntentSender
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import one.mortendnk.files.core.data.cleanup.AppUsage
import one.mortendnk.files.core.data.cleanup.CleanupFile
import one.mortendnk.files.core.data.cleanup.CleanupRepository
import one.mortendnk.files.core.data.settings.SettingsRepository
import one.mortendnk.files.core.data.trash.TrashRepository
import javax.inject.Inject

enum class CleanupTab { OVERVIEW, LARGE, DUPLICATES, SIMILAR, APPS }

/** The scanned categories (everything except the overview). */
val ScanTabs = listOf(CleanupTab.LARGE, CleanupTab.DUPLICATES, CleanupTab.SIMILAR, CleanupTab.APPS)

enum class TypeFilter { ALL, IMAGES, VIDEOS, AUDIO, DOCUMENTS, ARCHIVES, OTHER }

fun TypeFilter.matches(mime: String?): Boolean {
    val m = mime.orEmpty()
    val document = m.startsWith("text/") || m == "application/pdf" || "document" in m || "sheet" in m ||
        "presentation" in m || "msword" in m || "ms-excel" in m || "ms-powerpoint" in m || "epub" in m
    val archive = "zip" in m || "x-7z" in m || "x-tar" in m || "x-rar" in m || "gzip" in m || "x-xz" in m ||
        "zstd" in m || "x-bzip" in m || "android.package-archive" in m
    return when (this) {
        TypeFilter.ALL -> true
        TypeFilter.IMAGES -> m.startsWith("image/")
        TypeFilter.VIDEOS -> m.startsWith("video/")
        TypeFilter.AUDIO -> m.startsWith("audio/")
        TypeFilter.DOCUMENTS -> document
        TypeFilter.ARCHIVES -> archive
        TypeFilter.OTHER -> !m.startsWith("image/") && !m.startsWith("video/") && !m.startsWith("audio/") && !document && !archive
    }
}

sealed interface ScanState {
    data object Idle : ScanState
    data class Running(val done: Int, val total: Int) : ScanState
    data object Done : ScanState
}

data class CleanupState(
    val tab: CleanupTab = CleanupTab.OVERVIEW,
    val scan: Map<CleanupTab, ScanState> = emptyMap(),
    val large: List<CleanupFile> = emptyList(),
    val largeFilter: TypeFilter = TypeFilter.ALL,
    val duplicates: List<List<CleanupFile>> = emptyList(),
    val similar: List<List<CleanupFile>> = emptyList(),
    val apps: List<AppUsage> = emptyList(),
    val selected: Set<Uri> = emptySet(),
    val usageAccess: Boolean = false,
    val trashSupported: Boolean = false,
    val confirmDelete: Boolean = false,
) {
    val visibleLarge: List<CleanupFile> get() = large.filter { largeFilter.matches(it.mime) }

    /** Selected files of the current tab only, so that a selection never acts on hidden lists. */
    val selectedFiles: List<CleanupFile>
        get() = when (tab) {
            CleanupTab.LARGE -> visibleLarge
            CleanupTab.DUPLICATES -> duplicates.flatten()
            CleanupTab.SIMILAR -> similar.flatten()
            else -> emptyList()
        }.distinctBy { it.uri }.filter { it.uri in selected }
    val selectedBytes: Long get() = selectedFiles.sumOf { it.size }

    /** What each category could free: everything for large files and apps, all but one copy for groups. */
    fun savings(tab: CleanupTab): Long = when (tab) {
        CleanupTab.LARGE -> large.sumOf { it.size }
        CleanupTab.DUPLICATES -> duplicates.sumOf { g -> g.drop(1).sumOf { it.size } }
        CleanupTab.SIMILAR -> similar.sumOf { g -> g.drop(1).sumOf { it.size } }
        CleanupTab.APPS -> apps.sumOf { it.sizeBytes }
        CleanupTab.OVERVIEW -> 0
    }

    fun count(tab: CleanupTab): Int = when (tab) {
        CleanupTab.LARGE -> large.size
        CleanupTab.DUPLICATES -> duplicates.size
        CleanupTab.SIMILAR -> similar.size
        CleanupTab.APPS -> apps.size
        CleanupTab.OVERVIEW -> 0
    }
}

sealed interface CleanupEvent {
    data class Launch(val sender: IntentSender, val trash: Boolean) : CleanupEvent
    data class Message(val res: Int, val count: Int) : CleanupEvent
}

@HiltViewModel
class CleanupViewModel @Inject constructor(
    private val repository: CleanupRepository,
    private val settings: SettingsRepository,
    private val trash: TrashRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(CleanupState(usageAccess = repository.hasUsageAccess(), trashSupported = trash.isSupported))
    val state: StateFlow<CleanupState> = _state.asStateFlow()
    private val _events = Channel<CleanupEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()
    private val jobs = HashMap<CleanupTab, Job>()
    private var pending: List<CleanupFile> = emptyList()
    private var pendingUris: List<Uri> = emptyList()
    private var lastTrashed: List<Uri> = emptyList()

    fun selectTab(tab: CleanupTab) = _state.update { it.copy(tab = tab) }

    fun setLargeFilter(filter: TypeFilter) = _state.update { it.copy(largeFilter = filter) }

    fun onResume() = _state.update { it.copy(usageAccess = repository.hasUsageAccess()) }

    /** Runs every category one after another (they share the disk, parallel scans only compete). */
    fun scanAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        val job = viewModelScope.launch {
            for (tab in ScanTabs) {
                if (tab == CleanupTab.APPS && !repository.hasUsageAccess()) continue
                runScan(tab)
            }
        }
        ScanTabs.forEach { jobs[it] = job }
    }

    fun scan(tab: CleanupTab = _state.value.tab) {
        if (tab == CleanupTab.OVERVIEW) return scanAll()
        jobs[tab]?.cancel()
        jobs[tab] = viewModelScope.launch { runScan(tab) }
    }

    fun cancelScan(tab: CleanupTab = _state.value.tab) {
        val targets = if (tab == CleanupTab.OVERVIEW) ScanTabs else listOf(tab)
        targets.forEach { t -> jobs.remove(t)?.cancel() }
        _state.update { s ->
            s.copy(scan = s.scan + targets.filter { s.scan[it] is ScanState.Running }.associateWith { ScanState.Idle })
        }
    }

    private suspend fun runScan(tab: CleanupTab) {
        val s = settings.settings.first()
        setScan(tab, ScanState.Running(0, 0))
        val progress = { done: Int, total: Int -> setScan(tab, ScanState.Running(done, total)) }
        try {
            when (tab) {
                CleanupTab.LARGE -> {
                    val files = repository.largeFiles(s.largeFileThresholdBytes, s.includeHiddenInCleanup)
                    _state.update { it.copy(large = files) }
                }
                // In both group lists the first file is the one to keep (oldest copy, best photo);
                // the rest is preselected and reviewed by the user before anything happens.
                CleanupTab.DUPLICATES -> {
                    val groups = repository.duplicates(s.duplicateMinSizeBytes, s.includeHiddenInCleanup, progress)
                    _state.update { st -> st.copy(duplicates = groups, selected = st.selected + groups.preselection()) }
                }
                CleanupTab.SIMILAR -> {
                    val groups = repository.similarPhotos(s.similarPhotoDistance, s.includeHiddenInCleanup, progress)
                    _state.update { st -> st.copy(similar = groups, selected = st.selected + groups.preselection()) }
                }
                CleanupTab.APPS -> if (repository.hasUsageAccess()) {
                    val apps = repository.unusedApps(s.unusedAppDays)
                    _state.update { it.copy(apps = apps) }
                }
                CleanupTab.OVERVIEW -> Unit
            }
            setScan(tab, ScanState.Done)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setScan(tab, ScanState.Idle)
            _events.send(CleanupEvent.Message(R.plurals.cleanup_scan_failed, 1))
        }
    }

    private fun List<List<CleanupFile>>.preselection() = flatMap { g -> g.drop(1).map { it.uri } }

    private fun setScan(tab: CleanupTab, s: ScanState) = _state.update { it.copy(scan = it.scan + (tab to s)) }

    fun toggle(uri: Uri) = _state.update { s -> s.copy(selected = if (uri in s.selected) s.selected - uri else s.selected + uri) }

    fun moveToTrash() = launchRequest(trashed = true)

    fun requestDeleteForever() = _state.update { it.copy(confirmDelete = it.selectedFiles.isNotEmpty()) }
    fun dismissDelete() = _state.update { it.copy(confirmDelete = false) }

    fun deleteForever() {
        _state.update { it.copy(confirmDelete = false) }
        launchRequest(trashed = false)
    }

    /**
     * Hands the selection to the system trash or delete request. Trash and delete requests only
     * take media URIs, which [TrashRepository.prepare] resolves from the paths.
     */
    private fun launchRequest(trashed: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val files = _state.value.selectedFiles
        if (files.isEmpty()) return
        viewModelScope.launch {
            try {
                val prep = trash.prepare(files.map { it.path })
                if (prep.uris.isEmpty()) {
                    _events.send(CleanupEvent.Message(R.plurals.cleanup_not_trashable, files.size))
                    return@launch
                }
                val unresolved = prep.unresolved.toSet()
                pending = files.filter { it.path !in unresolved }
                pendingUris = if (trashed) prep.uris else emptyList()
                val sender = if (trashed) trash.setTrashed(prep.uris, trashed = true) else trash.delete(prep.uris)
                if (sender != null) _events.send(CleanupEvent.Launch(sender, trash = trashed)) else onResult(trashed, ok = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(CleanupEvent.Message(R.plurals.cleanup_not_trashable, files.size))
            }
        }
    }

    fun undoTrash() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || lastTrashed.isEmpty()) return
        val uris = lastTrashed
        lastTrashed = emptyList()
        viewModelScope.launch { trash.setTrashed(uris, trashed = false)?.let { _events.send(CleanupEvent.Launch(it, trash = false)) } }
    }

    /** Result of the system dialog. On success the items disappear from every list. */
    fun onResult(trashed: Boolean, ok: Boolean) {
        val uris = pending.map { it.uri }.toSet()
        val trashedUris = pendingUris
        pending = emptyList()
        pendingUris = emptyList()
        if (!ok || uris.isEmpty()) return
        if (trashed) lastTrashed = trashedUris
        _state.update { s ->
            s.copy(
                large = s.large.filterNot { it.uri in uris },
                duplicates = s.duplicates.map { g -> g.filterNot { it.uri in uris } }.filter { it.size > 1 },
                similar = s.similar.map { g -> g.filterNot { it.uri in uris } }.filter { it.size > 1 },
                selected = s.selected - uris,
            )
        }
        viewModelScope.launch {
            _events.send(CleanupEvent.Message(if (trashed) R.plurals.cleanup_trashed else R.plurals.cleanup_deleted, uris.size))
        }
    }
}
