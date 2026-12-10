/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import one.mortendnk.files.core.data.settings.AppSettings
import one.mortendnk.files.core.data.settings.SettingsRepository
import one.mortendnk.files.core.data.settings.ThemePreference
import one.mortendnk.files.core.data.trash.TrashRepository
import javax.inject.Inject

@Serializable
data class LicenseEntry(val artifact: String, val license: String, val url: String = "")

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: SettingsRepository,
    private val trash: TrashRepository,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _licenses = MutableStateFlow<List<LicenseEntry>>(emptyList())
    val licenses: StateFlow<List<LicenseEntry>> = _licenses.asStateFlow()

    val trashSupported: Boolean get() = trash.isSupported
    fun canManageMedia(): Boolean = trash.canManageMedia

    fun setTheme(v: ThemePreference) = viewModelScope.launch { repository.setTheme(v) }
    fun setDynamicColor(v: Boolean) = viewModelScope.launch { repository.setDynamicColor(v) }
    fun setPureBlack(v: Boolean) = viewModelScope.launch { repository.setPureBlack(v) }
    fun setShowHidden(v: Boolean) = viewModelScope.launch { repository.setShowHidden(v) }
    fun setUseTrash(v: Boolean) = viewModelScope.launch { repository.setUseTrash(v) }
    fun setRootEnabled(v: Boolean) = viewModelScope.launch { repository.setRootEnabled(v) }
    fun setLargeFileThresholdMb(mb: Int) = viewModelScope.launch { repository.setLargeFileThreshold(mb * 1_000_000L) }
    fun setDuplicateMinSizeKb(kb: Int) = viewModelScope.launch { repository.setDuplicateMinSize(kb * 1_000L) }
    fun setSimilarDistance(v: Int) = viewModelScope.launch { repository.setSimilarPhotoDistance(v) }
    fun setUnusedDays(v: Int) = viewModelScope.launch { repository.setUnusedAppDays(v) }
    fun setViewerIntentFilters(v: Boolean) = viewModelScope.launch {
        repository.setViewerIntentFiltersEnabled(v)
        // The alias carries the VIEW intent filters; disabling it hides the viewer from other apps.
        context.packageManager.setComponentEnabledSetting(
            android.content.ComponentName(context.packageName, "one.mortendnk.files.ViewerEntry"),
            if (v) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            android.content.pm.PackageManager.DONT_KILL_APP,
        )
    }

    fun loadLicenses() = viewModelScope.launch {
        if (_licenses.value.isNotEmpty()) return@launch
        _licenses.value = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("licenses.json").use { s ->
                    Json { ignoreUnknownKeys = true }.decodeFromString<List<LicenseEntry>>(s.readBytes().decodeToString())
                }
            }.getOrDefault(emptyList())
        }
    }
}
