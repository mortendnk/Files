/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable
import one.mortendnk.files.core.data.settings.ThemePreference
import one.mortendnk.files.core.designsystem.Spacing
import kotlin.math.roundToInt

@Serializable
data object SettingsRoute

@Serializable
data object LicensesRoute

fun NavGraphBuilder.settingsScreens(
    onOpenDrawer: () -> Unit,
    showDrawerButton: () -> Boolean,
    onOpenLicenses: () -> Unit,
    onBack: () -> Unit,
) {
    composable<SettingsRoute> { SettingsScreen(onOpenDrawer, showDrawerButton(), onOpenLicenses) }
    composable<LicensesRoute> { LicensesScreen(onBack) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onOpenDrawer: () -> Unit,
    showDrawerButton: Boolean,
    onOpenLicenses: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var canManageMedia by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canManageMedia = if (viewModel.canManageMedia()) 1 else 0 }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.settings_title)) },
            navigationIcon = {
                if (showDrawerButton) IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, stringResource(R.string.settings_open_menu)) }
            },
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Header(stringResource(R.string.settings_appearance))
            ThemePreference.entries.forEach { t ->
                ListItem(
                    modifier = Modifier.clickable(role = Role.RadioButton) { viewModel.setTheme(t) },
                    leadingContent = { RadioButton(selected = s.theme == t, onClick = null) },
                    headlineContent = {
                        Text(stringResource(when (t) {
                            ThemePreference.SYSTEM -> R.string.settings_theme_system
                            ThemePreference.LIGHT -> R.string.settings_theme_light
                            ThemePreference.DARK -> R.string.settings_theme_dark
                        }))
                    },
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SwitchRow(stringResource(R.string.settings_dynamic_color), stringResource(R.string.settings_dynamic_color_summary), s.dynamicColor, viewModel::setDynamicColor)
            }
            SwitchRow(stringResource(R.string.settings_pure_black), stringResource(R.string.settings_pure_black_summary), s.pureBlack, viewModel::setPureBlack)

            HorizontalDivider()
            Header(stringResource(R.string.settings_files))
            SwitchRow(stringResource(R.string.settings_show_hidden), null, s.showHidden, viewModel::setShowHidden)
            if (viewModel.trashSupported) {
                SwitchRow(stringResource(R.string.settings_use_trash), stringResource(R.string.settings_use_trash_summary), s.useTrash, viewModel::setUseTrash)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    ListItem(
                        modifier = Modifier.clickable {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:" + context.packageName)))
                            }
                        },
                        headlineContent = { Text(stringResource(R.string.settings_manage_media)) },
                        supportingContent = {
                            Text(stringResource(if (canManageMedia == 1) R.string.settings_manage_media_granted else R.string.settings_manage_media_summary))
                        },
                    )
                }
            }
            SwitchRow(stringResource(R.string.settings_root), stringResource(R.string.settings_root_summary), s.rootEnabled, viewModel::setRootEnabled)
            SwitchRow(stringResource(R.string.settings_viewer_filters), stringResource(R.string.settings_viewer_filters_summary), s.viewerIntentFiltersEnabled, viewModel::setViewerIntentFilters)

            HorizontalDivider()
            Header(stringResource(R.string.settings_cleanup))
            SliderRow(stringResource(R.string.settings_large_files, (s.largeFileThresholdBytes / 1_000_000).toInt()),
                (s.largeFileThresholdBytes / 1_000_000).toInt(), 10..1000, viewModel::setLargeFileThresholdMb)
            SliderRow(stringResource(R.string.settings_duplicate_min, (s.duplicateMinSizeBytes / 1000).toInt()),
                (s.duplicateMinSizeBytes / 1000).toInt(), 1..10_000, viewModel::setDuplicateMinSizeKb)
            SliderRow(stringResource(R.string.settings_similar_distance, s.similarPhotoDistance), s.similarPhotoDistance, 0..20, viewModel::setSimilarDistance)
            SliderRow(stringResource(R.string.settings_unused_days, s.unusedAppDays), s.unusedAppDays, 7..365, viewModel::setUnusedDays)

            HorizontalDivider()
            Header(stringResource(R.string.settings_about))
            val version = remember {
                runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
            }
            ListItem(headlineContent = { Text(stringResource(R.string.settings_version)) }, supportingContent = { Text(version) })
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_based_on)) },
                supportingContent = { Text(stringResource(R.string.settings_based_on_summary)) },
                modifier = Modifier.clickable { open(context, "https://github.com/zhanghai/MaterialFiles") },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_source)) },
                supportingContent = { Text("github.com/mortendnk/Files") },
                modifier = Modifier.clickable { open(context, "https://github.com/mortendnk/Files") },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_license)) },
                supportingContent = { Text(stringResource(R.string.settings_license_summary)) },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_licenses)) },
                modifier = Modifier.clickable(onClick = onOpenLicenses),
            )
        }
    }
}

private fun open(context: android.content.Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

@Composable
private fun Header(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = Spacing.l, top = Spacing.l, bottom = Spacing.xs),
    )
}

@Composable
private fun SwitchRow(title: String, summary: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        modifier = Modifier.clickable(role = Role.Switch) { onChange(!checked) },
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    )
}

@Composable
private fun SliderRow(title: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    var current by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = current,
            onValueChange = { current = it },
            onValueChangeFinished = { onChange(current.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val licenses by viewModel.licenses.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.loadLicenses() }
    val context = LocalContext.current
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.settings_licenses)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.settings_back)) } },
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            item {
                Text(
                    stringResource(R.string.settings_licenses_intro),
                    modifier = Modifier.padding(Spacing.l),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(licenses) { l ->
                ListItem(
                    headlineContent = { Text(l.artifact, style = MaterialTheme.typography.bodyMedium) },
                    supportingContent = { Text(l.license) },
                    modifier = Modifier.clickable(enabled = l.url.isNotEmpty()) { open(context, l.url) }.padding(vertical = 0.dp),
                )
            }
        }
    }
}
