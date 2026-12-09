/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.clipboard

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import one.mortendnk.files.core.filesystem.FsPath
import javax.inject.Inject
import javax.inject.Singleton

data class ClipboardContent(val paths: List<FsPath>, val cut: Boolean)

/** App wide clipboard for copy/cut and paste, shared by all tabs and screens. */
@Singleton
class FileClipboard @Inject constructor() {
    private val _content = MutableStateFlow<ClipboardContent?>(null)
    val content: StateFlow<ClipboardContent?> = _content.asStateFlow()

    fun copy(paths: List<FsPath>) { _content.value = ClipboardContent(paths, cut = false) }
    fun cut(paths: List<FsPath>) { _content.value = ClipboardContent(paths, cut = true) }
    fun clear() { _content.value = null }
}
