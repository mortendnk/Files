/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import one.mortendnk.files.core.designsystem.FilesTheme
import one.mortendnk.files.feature.viewer.ViewerRoute
import one.mortendnk.files.feature.viewer.ViewerSource
import one.mortendnk.files.feature.viewer.viewerScreen

/**
 * Entry point for other apps' "open with": shows a content:// URI in the built-in viewer.
 * Reached through the `ViewerEntry` alias, which Settings can disable.
 */
@AndroidEntryPoint
class ViewerActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val uri = intent?.data?.takeIf { it.scheme == "content" }
        if (uri == null) {
            finish()
            return
        }
        setContent {
            val theme by viewModel.theme.collectAsStateWithLifecycle()
            FilesTheme(theme) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = ViewerRoute(uri = uri.toString())) {
                    viewerScreen(
                        onBack = { finish() },
                        onOpenFolder = {},
                        onOpenProperties = {},
                        openWith = { source -> (source as? ViewerSource.Content)?.let { forward(it) } },
                        share = { source ->
                            (source as? ViewerSource.Content)?.let {
                                Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).setType(intent.type ?: "*/*").putExtra(Intent.EXTRA_STREAM, it.uri)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                    null,
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    private fun forward(source: ViewerSource.Content): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_VIEW).setDataAndType(source.uri, intent.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            null,
        )
}
