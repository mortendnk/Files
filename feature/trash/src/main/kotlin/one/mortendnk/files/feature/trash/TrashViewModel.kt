/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.trash

import android.content.IntentSender
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import one.mortendnk.files.core.data.trash.TrashRepository
import one.mortendnk.files.core.data.trash.TrashedItem
import javax.inject.Inject

data class TrashUiState(
    val supported: Boolean = true,
    val loading: Boolean = true,
    val items: List<TrashedItem> = emptyList(),
    val selection: Set<Uri> = emptySet(),
    /** Pending confirmation for permanent deletion (items to delete). */
    val confirmDelete: List<TrashedItem>? = null,
    val canManageMedia: Boolean = false,
) {
    val totalBytes: Long get() = items.sumOf { it.size }
}

enum class TrashAction { RESTORE, DELETE }

sealed interface TrashEvent {
    data class Launch(val sender: IntentSender, val action: TrashAction, val count: Int) : TrashEvent
    data class Done(val action: TrashAction, val count: Int) : TrashEvent
}

@HiltViewModel
class TrashViewModel @Inject constructor(private val trash: TrashRepository) : ViewModel() {

    private val _state = MutableStateFlow(TrashUiState(supported = trash.isSupported))
    val state: StateFlow<TrashUiState> = _state.asStateFlow()

    private val _events = Channel<TrashEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var pending: Pair<TrashAction, Int>? = null

    init { load() }

    fun load() {
        _state.update { it.copy(canManageMedia = trash.canManageMedia) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            _state.update { it.copy(loading = false) }
            return
        }
        viewModelScope.launch {
            val items = trash.trashedItems()
            _state.update { s ->
                s.copy(loading = false, items = items, selection = s.selection.filterTo(HashSet()) { u -> items.any { it.uri == u } })
            }
        }
    }

    fun toggle(item: TrashedItem) = _state.update {
        it.copy(selection = if (item.uri in it.selection) it.selection - item.uri else it.selection + item.uri)
    }

    fun selectAll() = _state.update { s -> s.copy(selection = s.items.mapTo(HashSet()) { it.uri }) }
    fun clearSelection() = _state.update { it.copy(selection = emptySet()) }

    private fun selected(): List<TrashedItem> = _state.value.let { s -> s.items.filter { it.uri in s.selection } }

    fun restore(items: List<TrashedItem> = selected()) {
        if (items.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        viewModelScope.launch {
            trash.ensureOriginalFolders(items)
            pending = TrashAction.RESTORE to items.size
            val sender = trash.setTrashed(items.map { it.uri }, trashed = false)
            if (sender != null) _events.send(TrashEvent.Launch(sender, TrashAction.RESTORE, items.size)) else onResult(ok = true)
        }
    }

    /** Asks for confirmation first; [confirmDelete] performs it. */
    fun requestDelete(items: List<TrashedItem> = selected()) {
        if (items.isNotEmpty()) _state.update { it.copy(confirmDelete = items) }
    }

    fun requestEmpty() = requestDelete(_state.value.items)

    fun dismissConfirm() = _state.update { it.copy(confirmDelete = null) }

    fun confirmDelete() {
        val items = _state.value.confirmDelete ?: return
        _state.update { it.copy(confirmDelete = null) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        pending = TrashAction.DELETE to items.size
        viewModelScope.launch {
            val sender = trash.delete(items.map { it.uri })
            if (sender != null) _events.send(TrashEvent.Launch(sender, TrashAction.DELETE, items.size)) else onResult(ok = true)
        }
    }

    fun onResult(ok: Boolean) {
        val (action, count) = pending ?: return
        pending = null
        if (ok) {
            clearSelection()
            viewModelScope.launch { _events.send(TrashEvent.Done(action, count)) }
        }
        load()
    }
}
