/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.launch
import one.mortendnk.files.core.common.ByteFormat
import one.mortendnk.files.core.data.storage.StandardFolder
import one.mortendnk.files.core.data.storage.VolumeKind
import one.mortendnk.files.core.designsystem.Spacing
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.feature.browser.BrowserRoute
import one.mortendnk.files.feature.browser.browserScreen
import one.mortendnk.files.feature.settings.LicensesRoute
import one.mortendnk.files.feature.settings.SettingsRoute
import one.mortendnk.files.feature.settings.settingsScreens
import one.mortendnk.files.feature.cleanup.CleanupRoute
import one.mortendnk.files.feature.cleanup.cleanupScreen
import one.mortendnk.files.feature.viewer.ViewerRoute
import one.mortendnk.files.feature.viewer.ViewerSource
import one.mortendnk.files.feature.viewer.viewerScreen
import one.mortendnk.files.feature.properties.PropertiesRoute
import one.mortendnk.files.feature.properties.propertiesScreen
import one.mortendnk.files.feature.connections.ConnectionEditRoute
import one.mortendnk.files.feature.connections.ConnectionsRoute
import one.mortendnk.files.feature.connections.connectionScreens
import one.mortendnk.files.feature.trash.TrashRoute
import one.mortendnk.files.feature.trash.trashScreen

@Composable
fun FilesApp(viewModel: MainViewModel, requestedPath: MutableState<FsPath?>) {
    var hasAccess by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun check() {
        hasAccess = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        check()
        viewModel.refreshVolumes()
    }
    if (!hasAccess) {
        StorageAccessScreen(onGranted = ::check)
        return
    }
    NotificationPermissionRequest()
    AppShell(viewModel, requestedPath)
}

/** Explains why all-files access is needed and opens the system setting. */
@Composable
private fun StorageAccessScreen(onGranted: () -> Unit) {
    val context = LocalContext.current
    val legacyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onGranted() }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(Spacing.xxl).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Outlined.FolderOpen, null, Modifier.padding(Spacing.l), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.access_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(Spacing.m))
            Text(
                stringResource(R.string.access_message),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.xl))
            Button(onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName))
                    runCatching { context.startActivity(intent) }
                        .onFailure { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                } else {
                    legacyLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                }
            }) { Text(stringResource(R.string.access_grant)) }
        }
    }
}

@Composable
private fun NotificationPermissionRequest() {
    if (Build.VERSION.SDK_INT < 33) return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun AppShell(viewModel: MainViewModel, requestedPath: MutableState<FsPath?>) {
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val windowInfo = currentWindowAdaptiveInfo()
    val expanded = windowInfo.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)

    LaunchedEffect(requestedPath.value) {
        requestedPath.value?.let {
            navController.openFolder(it)
            requestedPath.value = null
        }
    }

    val navigate: (AppDestination) -> Unit = { dest ->
        scope.launch { drawerState.close() }
        when (dest) {
            is AppDestination.Folder -> navController.openFolder(dest.path)
            AppDestination.Trash -> navController.openTopLevel(TrashRoute)
            AppDestination.Settings -> navController.openTopLevel(SettingsRoute)
            AppDestination.Connections -> navController.openTopLevel(ConnectionsRoute)
            AppDestination.Cleanup -> navController.openTopLevel(CleanupRoute)
        }
    }
    val drawer: @Composable () -> Unit = { DrawerContent(viewModel, navigate) }
    val content: @Composable () -> Unit = {
        NavHost(navController, startDestination = BrowserRoute()) {
            browserScreen(
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenFile = { path -> navController.navigate(ViewerRoute(path = path.serialize())) },
                onOpenProperties = { path -> navController.navigate(PropertiesRoute(path.serialize())) },
                showDrawerButton = { !expanded },
            )
            connectionScreens(
                onOpenDrawer = { scope.launch { drawerState.open() } },
                showDrawerButton = { !expanded },
                onEdit = { id -> navController.navigate(ConnectionEditRoute(id)) },
                onOpen = { path -> navController.openFolder(path) },
                onBack = { navController.popBackStack() },
            )
            viewerScreen(
                onBack = { navController.popBackStack() },
                onOpenFolder = { path -> navController.openFolder(path) },
                onOpenProperties = { path -> navController.navigate(PropertiesRoute(path.serialize())) },
                openWith = { source -> (source as? ViewerSource.Fs)?.let { sharing(navController).openWithIntent(it.path) } },
                share = { source -> (source as? ViewerSource.Fs)?.let { sharing(navController).shareIntent(listOf(it.path)) } },
            )
            cleanupScreen(
                onOpenDrawer = { scope.launch { drawerState.open() } },
                showDrawerButton = { !expanded },
                onOpenFile = { path -> navController.navigate(ViewerRoute(path = path.serialize())) },
            )
            propertiesScreen(onBack = { navController.popBackStack() })
            trashScreen(onOpenDrawer = { scope.launch { drawerState.open() } }, showDrawerButton = { !expanded })
            settingsScreens(
                onOpenDrawer = { scope.launch { drawerState.open() } },
                showDrawerButton = { !expanded },
                onOpenLicenses = { navController.navigate(LicensesRoute) },
                onBack = { navController.popBackStack() },
            )
        }
    }
    if (expanded) {
        PermanentNavigationDrawer(drawerContent = { PermanentDrawerSheet(Modifier.width(300.dp)) { drawer() } }) { content() }
    } else {
        ModalNavigationDrawer(drawerState = drawerState, drawerContent = { ModalDrawerSheet { drawer() } }) { content() }
    }
}

private fun sharing(navController: NavHostController) =
    dagger.hilt.android.EntryPointAccessors.fromApplication(navController.context.applicationContext, AppEntryPoint::class.java).sharing()

sealed interface AppDestination {
    data class Folder(val path: FsPath) : AppDestination
    data object Trash : AppDestination
    data object Cleanup : AppDestination
    data object Connections : AppDestination
    data object Settings : AppDestination
}

/** Top-level screens sit directly above the browser so Back returns to the files. */
private fun NavHostController.openTopLevel(route: Any) {
    navigate(route) {
        popUpTo<BrowserRoute> { saveState = false }
        launchSingleTop = true
    }
}

private fun NavHostController.openFolder(path: FsPath) {
    navigate(BrowserRoute(path.serialize())) {
        popUpTo(graph.id) { inclusive = true }
        launchSingleTop = true
    }
}

@Composable
private fun DrawerContent(viewModel: MainViewModel, navigate: (AppDestination) -> Unit) {
    val volumes by viewModel.volumes.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val connections by viewModel.connections.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = Spacing.m)) {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = Spacing.l),
        )
        DrawerSection(stringResource(R.string.drawer_storage))
        volumes.forEach { v ->
            val icon = when (v.kind) {
                VolumeKind.INTERNAL -> Icons.Outlined.PhoneAndroid
                VolumeKind.SD_CARD -> Icons.Outlined.SdCard
                VolumeKind.USB -> Icons.Outlined.Usb
                VolumeKind.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
            }
            NavigationDrawerItem(
                icon = { Icon(icon, null) },
                label = {
                    Column {
                        Text(v.description)
                        val used = v.totalBytes - v.freeBytes
                        Text(
                            stringResource(R.string.drawer_free_of, ByteFormat.format(v.freeBytes), ByteFormat.format(v.totalBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (v.totalBytes > 0) {
                            LinearProgressIndicator(
                                progress = { used.toFloat() / v.totalBytes },
                                modifier = Modifier.padding(top = Spacing.xs).fillMaxWidth(),
                            )
                        }
                    }
                },
                selected = false,
                onClick = { navigate(AppDestination.Folder(v.root)) },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
            )
        }
        HorizontalDivider(Modifier.padding(vertical = Spacing.s, horizontal = 28.dp))
        DrawerSection(stringResource(R.string.drawer_folders))
        viewModel.standardFolders().forEach { (folder, path) ->
            DrawerLink(folder.icon(), stringResource(folder.label())) { navigate(AppDestination.Folder(path)) }
        }
        if (bookmarks.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = Spacing.s, horizontal = 28.dp))
            DrawerSection(stringResource(R.string.drawer_bookmarks))
            bookmarks.forEach { b ->
                DrawerLink(Icons.Outlined.Bookmark, b.name) { navigate(AppDestination.Folder(b.path)) }
            }
        }
        if (connections.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = Spacing.s, horizontal = 28.dp))
            DrawerSection(stringResource(R.string.drawer_connections))
            connections.forEach { c ->
                DrawerLink(Icons.Outlined.Cloud, c.name) { navigate(AppDestination.Folder(c.startPath)) }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = Spacing.s, horizontal = 28.dp))
        DrawerLink(Icons.Outlined.Delete, stringResource(R.string.drawer_trash)) { navigate(AppDestination.Trash) }
        DrawerLink(Icons.Outlined.CleaningServices, stringResource(R.string.drawer_cleanup)) { navigate(AppDestination.Cleanup) }
        DrawerLink(Icons.Outlined.Cloud, stringResource(R.string.drawer_connections)) { navigate(AppDestination.Connections) }
        DrawerLink(Icons.Outlined.Settings, stringResource(R.string.drawer_settings)) { navigate(AppDestination.Settings) }
    }
}

@Composable
private fun DrawerSection(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = Spacing.s),
    )
}

@Composable
private fun DrawerLink(icon: ImageVector, label: String, selected: Boolean = false, onClick: () -> Unit) {
    NavigationDrawerItem(
        icon = { Icon(icon, null) },
        label = { Text(label) },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
    )
}

private fun StandardFolder.icon(): ImageVector = when (this) {
    StandardFolder.DOWNLOADS -> Icons.Outlined.Download
    StandardFolder.DCIM -> Icons.Outlined.PhotoCamera
    StandardFolder.PICTURES -> Icons.Outlined.Image
    StandardFolder.DOCUMENTS -> Icons.Outlined.Description
    StandardFolder.MUSIC -> Icons.Outlined.MusicNote
    StandardFolder.MOVIES -> Icons.Outlined.Movie
}

private fun StandardFolder.label(): Int = when (this) {
    StandardFolder.DOWNLOADS -> R.string.folder_downloads
    StandardFolder.DCIM -> R.string.folder_camera
    StandardFolder.PICTURES -> R.string.folder_pictures
    StandardFolder.DOCUMENTS -> R.string.folder_documents
    StandardFolder.MUSIC -> R.string.folder_music
    StandardFolder.MOVIES -> R.string.folder_movies
}

