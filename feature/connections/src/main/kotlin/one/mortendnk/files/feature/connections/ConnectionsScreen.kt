/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.connections

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable
import one.mortendnk.files.core.data.connections.Connection
import one.mortendnk.files.core.designsystem.EmptyState
import one.mortendnk.files.core.filesystem.FsPath

@Serializable
data object ConnectionsRoute

/** id 0 = new connection. */
@Serializable
data class ConnectionEditRoute(val id: Long = 0)

fun NavGraphBuilder.connectionScreens(
    onOpenDrawer: () -> Unit,
    showDrawerButton: () -> Boolean,
    onEdit: (Long) -> Unit,
    onOpen: (FsPath) -> Unit,
    onBack: () -> Unit,
) {
    composable<ConnectionsRoute> { ConnectionsScreen(onOpenDrawer, showDrawerButton(), onEdit, onOpen) }
    composable<ConnectionEditRoute> { ConnectionEditScreen(onBack) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionsScreen(
    onOpenDrawer: () -> Unit,
    showDrawerButton: Boolean,
    onEdit: (Long) -> Unit,
    onOpen: (FsPath) -> Unit,
    viewModel: ConnectionsViewModel = hiltViewModel(),
) {
    val connections by viewModel.connections.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<Connection?>(null) }
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) viewModel.addDocumentTree(uri, onOpen)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.connections_title)) },
                navigationIcon = {
                    if (showDrawerButton) IconButton(onClick = onOpenDrawer) { Icon(Icons.Filled.Menu, stringResource(R.string.connections_open_menu)) }
                },
                actions = {
                    IconButton(onClick = { pickTree.launch(null) }) {
                        Icon(Icons.Outlined.CreateNewFolder, stringResource(R.string.connections_add_folder))
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onEdit(0) },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(stringResource(R.string.connections_add)) },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (connections.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.Cloud,
                    title = stringResource(R.string.connections_empty),
                    message = stringResource(R.string.connections_empty_message),
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(connections, key = { it.id }) { c ->
                        ConnectionRow(c, onOpen = { onOpen(c.startPath) }, onEdit = { onEdit(c.id) }, onDelete = { deleting = c })
                    }
                }
            }
        }
    }
    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.connections_delete_title, c.name)) },
            text = { Text(stringResource(R.string.connections_delete_message)) },
            confirmButton = {
                Button(
                    onClick = { viewModel.delete(c); deleting = null },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text(stringResource(R.string.connections_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}


@Composable
private fun ConnectionRow(c: Connection, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen),
        leadingContent = { Icon(Icons.Outlined.Cloud, null) },
        headlineContent = { Text(c.name) },
        supportingContent = {
            val user = if (c.username.isNotEmpty()) c.username + "@" else ""
            val port = if (c.port != c.protocol.defaultPort) ":${c.port}" else ""
            Text("${c.protocol.label()} · $user${c.host}$port")
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.connections_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.connections_edit)) },
                        leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                        onClick = { menu = false; onEdit() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.connections_delete)) },
                        leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                        onClick = { menu = false; onDelete() },
                    )
                }
            }
        },
    )
}

