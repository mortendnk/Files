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
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import one.mortendnk.files.core.designsystem.FilesTheme
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.feature.browser.EXTRA_SHORTCUT_PATH

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    /** Path requested by a home screen shortcut or a "resource/folder" VIEW intent. */
    private val requestedPath = mutableStateOf<FsPath?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val theme by viewModel.theme.collectAsStateWithLifecycle()
            FilesTheme(theme) {
                FilesApp(viewModel, requestedPath)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val serialized = intent?.getStringExtra(EXTRA_SHORTCUT_PATH) ?: return
        requestedPath.value = runCatching { FsPath.parse(serialized) }.getOrNull()
    }
}
