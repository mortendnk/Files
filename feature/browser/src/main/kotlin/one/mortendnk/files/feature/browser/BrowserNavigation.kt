/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.browser

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import kotlinx.serialization.Serializable
import one.mortendnk.files.core.filesystem.FsPath

/** Browser destination. [path] is a serialized [FsPath]; null opens the primary storage. */
@Serializable
data class BrowserRoute(val path: String? = null)

fun NavGraphBuilder.browserScreen(
    onOpenDrawer: () -> Unit,
    onOpenFile: (FsPath) -> Unit,
    onOpenProperties: (FsPath) -> Unit,
    showDrawerButton: () -> Boolean,
) {
    composable<BrowserRoute> {
        BrowserScreen(
            onOpenDrawer = onOpenDrawer,
            onOpenFile = onOpenFile,
            onOpenProperties = onOpenProperties,
            showDrawerButton = showDrawerButton(),
        )
    }
}
