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

enum class CleanupTab { LARGE, DUPLICATES, SIMILAR, APPS }

sealed interface ScanState {
    data object Idle : ScanState
    data class Running(val done: Int, val total: Int) : ScanState
    data object Done : ScanState
}

data class CleanupState(
    val tab: CleanupTab = CleanupTab.LARGE,
    val scan: Map<CleanupTab, ScanState> = emptyMap(),
    val large: List<CleanupFile> = emptyList(),
    val duplicates: List<List<CleanupFile>> = emptyList(),
    val similar: List<List<CleanupFile>> = emptyList(),
    val apps: List<AppUsage> = emptyList(),
    val selected: Set<Uri> = emptySet(),
    val usageAccess: Boolean = false,
    val trashSupported: Boolean = false,
    val confirmDelete: Boolean = false,
) {
    val selectedFiles: List<CleanupFile>
        get() = (large + duplicates.flatten() + similar.flatten()).distinctBy { it.uri }.filter { it.uri in selected }
    val selectedBytes: Long get() = selectedFiles.sumOf { it.size }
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

    fun onResume() = _state.update { it.copy(usageAccess = repository.hasUsageAccess()) }

    fun scan(tab: CleanupTab = _state.value.tab) {
        jobs[tab]?.cancel()
        jobs[tab] = viewModelScope.launch {
            val s = settings.settings.first()
            setScan(tab, ScanState.Running(0, 0))
            val progress = { done: Int, total: Int -> setScan(tab, ScanState.Running(done, total)) }
            when (tab) {
                CleanupTab.LARGE -> {
                    val files = repository.largeFiles(s.largeFileThresholdBytes, s.includeHiddenInCleanup)
                    _state.update { it.copy(large = files) }
                }
                CleanupTab.DUPLICATES -> {
                    val groups = repository.duplicates(s.duplicateMinSizeBytes, s.includeHiddenInCleanup, progress)
                    // Preselect every copy except the oldest of each group; the user reviews before anything happens.
                    _state.update { st -> st.copy(duplicates = groups, selected = st.selected + groups.flatMap { g -> g.drop(1).map { it.uri } }) }
                }
                CleanupTab.SIMILAR -> {
                    val groups = repository.similarPhotos(s.similarPhotoDistance, s.includeHiddenInCleanup, progress)
                    _state.update { it.copy(similar = groups) }
                }
                CleanupTab.APPS -> if (repository.hasUsageAccess()) {
                    val apps = repository.unusedApps(s.unusedAppDays)
                    _state.update { it.copy(apps = apps) }
                }
            }
            setScan(tab, ScanState.Done)
        }
    }

    private fun setScan(tab: CleanupTab, s: ScanState) = _state.update { it.copy(scan = it.scan + (tab to s)) }

    fun toggle(uri: Uri) = _state.update { s -> s.copy(selected = if (uri in s.selected) s.selected - uri else s.selected + uri) }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    fun moveToTrash() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val files = _state.value.selectedFiles
        if (files.isEmpty()) return
        viewModelScope.launch {
            try {
                // createTrashRequest only takes media/download URIs; prepare() resolves the right ones.
                val prep = trash.prepare(files.map { it.path })
                if (prep.uris.isEmpty()) {
                    _events.send(CleanupEvent.Message(R.plurals.cleanup_not_trashable, prep.unresolved.size))
                    return@launch
                }
                val resolved = prep.unresolved.toSet()
                pending = files.filter { it.path !in resolved }
                pendingUris = prep.uris
                _events.send(CleanupEvent.Launch(trash.trashRequest(prep.uris, trashed = true), trash = true))
            } catch (e: Exception) {
                _events.send(CleanupEvent.Message(R.plurals.cleanup_not_trashable, files.size))
            }
        }
    }

    fun requestDeleteForever() = _state.update { it.copy(confirmDelete = it.selected.isNotEmpty()) }
    fun dismissDelete() = _state.update { it.copy(confirmDelete = false) }

    fun deleteForever() {
        _state.update { it.copy(confirmDelete = false) }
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
                val resolved = prep.unresolved.toSet()
                pending = files.filter { it.path !in resolved }
                pendingUris = emptyList()
                // The system shows its own confirmation in addition to ours.
                _events.send(CleanupEvent.Launch(trash.deleteRequest(prep.uris), trash = false))
            } catch (e: Exception) {
                _events.send(CleanupEvent.Message(R.plurals.cleanup_not_trashable, files.size))
            }
        }
    }

    fun undoTrash() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || lastTrashed.isEmpty()) return
        val uris = lastTrashed
        lastTrashed = emptyList()
        viewModelScope.launch { _events.send(CleanupEvent.Launch(trash.trashRequest(uris, trashed = false), trash = false)) }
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
