/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import one.mortendnk.files.core.data.bookmarks.Bookmark
import one.mortendnk.files.core.data.bookmarks.BookmarkRepository
import one.mortendnk.files.core.data.connections.Connection
import one.mortendnk.files.core.data.connections.ConnectionRepository
import one.mortendnk.files.core.data.settings.AppSettings
import one.mortendnk.files.core.data.settings.SettingsRepository
import one.mortendnk.files.core.data.settings.ThemePreference
import one.mortendnk.files.core.data.storage.StandardFolder
import one.mortendnk.files.core.data.storage.StorageRepository
import one.mortendnk.files.core.data.storage.Volume
import one.mortendnk.files.core.designsystem.ThemeMode
import one.mortendnk.files.core.designsystem.ThemeSettings
import one.mortendnk.files.core.filesystem.FsPath
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
    bookmarkRepository: BookmarkRepository,
    connectionRepository: ConnectionRepository,
    private val storage: StorageRepository,
) : ViewModel() {

    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val theme: StateFlow<ThemeSettings> = settingsRepository.settings.map {
        ThemeSettings(
            mode = when (it.theme) {
                ThemePreference.SYSTEM -> ThemeMode.SYSTEM
                ThemePreference.LIGHT -> ThemeMode.LIGHT
                ThemePreference.DARK -> ThemeMode.DARK
            },
            dynamicColor = it.dynamicColor,
            pureBlack = it.pureBlack,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeSettings())

    val bookmarks: StateFlow<List<Bookmark>> =
        bookmarkRepository.bookmarks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val connections: StateFlow<List<Connection>> =
        connectionRepository.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _volumes = MutableStateFlow<List<Volume>>(emptyList())
    val volumes: StateFlow<List<Volume>> = _volumes.asStateFlow()

    fun standardFolders(): List<Pair<StandardFolder, FsPath>> =
        StandardFolder.entries.map { it to storage.standardFolder(it) }

    fun refreshVolumes() = viewModelScope.launch { _volumes.value = storage.volumes() }
}
