/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

enum class ThemePreference { SYSTEM, LIGHT, DARK }
enum class SortBy { NAME, SIZE, MODIFIED, TYPE }
enum class ViewMode { LIST, GRID }

data class AppSettings(
    val theme: ThemePreference = ThemePreference.SYSTEM,
    val dynamicColor: Boolean = true,
    val pureBlack: Boolean = false,
    val showHidden: Boolean = false,
    val sortBy: SortBy = SortBy.NAME,
    val sortDescending: Boolean = false,
    val foldersFirst: Boolean = true,
    val viewMode: ViewMode = ViewMode.LIST,
    val useTrash: Boolean = true,
    val rootEnabled: Boolean = false,
    val largeFileThresholdBytes: Long = 50L * 1000 * 1000,
    val duplicateMinSizeBytes: Long = 100L * 1000,
    val similarPhotoDistance: Int = 8,
    val unusedAppDays: Int = 30,
    val includeHiddenInCleanup: Boolean = false,
    val openWithOtherAppsByDefault: Set<String> = emptySet(),
    val viewerIntentFiltersEnabled: Boolean = true,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** All user preferences, stored with DataStore. Never contains secrets (see core:security). */
@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext context: Context) {

    private val store = context.dataStore

    private object Keys {
        val theme = stringPreferencesKey("theme")
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val pureBlack = booleanPreferencesKey("pure_black")
        val showHidden = booleanPreferencesKey("show_hidden")
        val sortBy = stringPreferencesKey("sort_by")
        val sortDescending = booleanPreferencesKey("sort_descending")
        val foldersFirst = booleanPreferencesKey("folders_first")
        val viewMode = stringPreferencesKey("view_mode")
        val useTrash = booleanPreferencesKey("use_trash")
        val rootEnabled = booleanPreferencesKey("root_enabled")
        val largeFileThreshold = longPreferencesKey("large_file_threshold")
        val duplicateMinSize = longPreferencesKey("duplicate_min_size")
        val similarDistance = intPreferencesKey("similar_distance")
        val unusedAppDays = intPreferencesKey("unused_app_days")
        val includeHiddenInCleanup = booleanPreferencesKey("cleanup_include_hidden")
        val openWithOther = stringPreferencesKey("open_with_other_types")
        val viewerIntentFilters = booleanPreferencesKey("viewer_intent_filters")
    }

    val settings: Flow<AppSettings> = store.data.map { p ->
        val d = AppSettings()
        AppSettings(
            theme = p[Keys.theme].toEnum(d.theme),
            dynamicColor = p[Keys.dynamicColor] ?: d.dynamicColor,
            pureBlack = p[Keys.pureBlack] ?: d.pureBlack,
            showHidden = p[Keys.showHidden] ?: d.showHidden,
            sortBy = p[Keys.sortBy].toEnum(d.sortBy),
            sortDescending = p[Keys.sortDescending] ?: d.sortDescending,
            foldersFirst = p[Keys.foldersFirst] ?: d.foldersFirst,
            viewMode = p[Keys.viewMode].toEnum(d.viewMode),
            useTrash = p[Keys.useTrash] ?: d.useTrash,
            rootEnabled = p[Keys.rootEnabled] ?: d.rootEnabled,
            largeFileThresholdBytes = p[Keys.largeFileThreshold] ?: d.largeFileThresholdBytes,
            duplicateMinSizeBytes = p[Keys.duplicateMinSize] ?: d.duplicateMinSizeBytes,
            similarPhotoDistance = p[Keys.similarDistance] ?: d.similarPhotoDistance,
            unusedAppDays = p[Keys.unusedAppDays] ?: d.unusedAppDays,
            includeHiddenInCleanup = p[Keys.includeHiddenInCleanup] ?: d.includeHiddenInCleanup,
            openWithOtherAppsByDefault = p[Keys.openWithOther]?.split(',')?.filter { it.isNotEmpty() }?.toSet()
                ?: d.openWithOtherAppsByDefault,
            viewerIntentFiltersEnabled = p[Keys.viewerIntentFilters] ?: d.viewerIntentFiltersEnabled,
        )
    }.distinctUntilChanged()

    suspend fun setTheme(value: ThemePreference) = edit { it[Keys.theme] = value.name }
    suspend fun setDynamicColor(value: Boolean) = edit { it[Keys.dynamicColor] = value }
    suspend fun setPureBlack(value: Boolean) = edit { it[Keys.pureBlack] = value }
    suspend fun setShowHidden(value: Boolean) = edit { it[Keys.showHidden] = value }
    suspend fun setSort(by: SortBy, descending: Boolean) = edit {
        it[Keys.sortBy] = by.name
        it[Keys.sortDescending] = descending
    }
    suspend fun setFoldersFirst(value: Boolean) = edit { it[Keys.foldersFirst] = value }
    suspend fun setViewMode(value: ViewMode) = edit { it[Keys.viewMode] = value.name }
    suspend fun setUseTrash(value: Boolean) = edit { it[Keys.useTrash] = value }
    suspend fun setRootEnabled(value: Boolean) = edit { it[Keys.rootEnabled] = value }
    suspend fun setLargeFileThreshold(bytes: Long) = edit { it[Keys.largeFileThreshold] = bytes }
    suspend fun setDuplicateMinSize(bytes: Long) = edit { it[Keys.duplicateMinSize] = bytes }
    suspend fun setSimilarPhotoDistance(value: Int) = edit { it[Keys.similarDistance] = value }
    suspend fun setUnusedAppDays(value: Int) = edit { it[Keys.unusedAppDays] = value }
    suspend fun setIncludeHiddenInCleanup(value: Boolean) = edit { it[Keys.includeHiddenInCleanup] = value }
    suspend fun setOpenWithOtherApp(type: String, other: Boolean) = edit { p ->
        val current = p[Keys.openWithOther]?.split(',')?.filter { it.isNotEmpty() }?.toMutableSet() ?: mutableSetOf()
        if (other) current += type else current -= type
        p[Keys.openWithOther] = current.joinToString(",")
    }
    suspend fun setViewerIntentFiltersEnabled(value: Boolean) = edit { it[Keys.viewerIntentFilters] = value }

    /** Returns Unit so DataStore types do not leak into callers' signatures. */
    private suspend fun edit(block: suspend (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        store.edit(block)
    }

    private inline fun <reified E : Enum<E>> String?.toEnum(default: E): E =
        this?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default
}
