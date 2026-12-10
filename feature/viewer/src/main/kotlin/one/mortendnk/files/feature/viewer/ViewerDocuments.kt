/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NavigateBefore
import androidx.compose.material.icons.automirrored.outlined.NavigateNext
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import java.io.File

/** Text or table quick view of an office document, with "Open with" always at hand. */
@Composable
internal fun OfficeView(content: OfficeContent, onOpenWith: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.viewer_office_quick), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenWith) { Text(stringResource(R.string.viewer_open_with)) }
            }
        }
        when (content) {
            is OfficeContent.Text -> SelectionContainer {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(content.paragraphs) { Text(it, style = MaterialTheme.typography.bodyLarge) }
                }
            }
            is OfficeContent.Sheets -> {
                var sheet by rememberSaveable { mutableIntStateOf(0) }
                if (content.sheets.size > 1) {
                    PrimaryScrollableTabRow(selectedTabIndex = sheet, edgePadding = 8.dp) {
                        content.sheets.forEachIndexed { i, sh -> Tab(selected = i == sheet, onClick = { sheet = i }, text = { Text(sh.name) }) }
                    }
                }
                val rows = content.sheets.getOrNull(sheet)?.rows.orEmpty()
                RowsTable(rows, partial = rows.size >= 5000)
            }
        }
    }
}

/** Plain reading view: chapter navigation and font size; colours follow the app theme. */
@Composable
internal fun EbookView(book: EpubBook, chapter: Int, onChapter: (Int) -> Unit) {
    var size by rememberSaveable { mutableIntStateOf(18) }
    var menu by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(chapter) { list.scrollToItem(0) }
    val current = book.chapters[chapter]
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onChapter(chapter - 1) }, enabled = chapter > 0) {
                Icon(Icons.AutoMirrored.Outlined.NavigateBefore, stringResource(R.string.viewer_previous_chapter))
            }
            Column(Modifier.weight(1f)) {
                TextButton(onClick = { menu = true }) {
                    Text("${chapter + 1}/${book.chapters.size} · ${current.title}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    book.chapters.forEachIndexed { i, c ->
                        DropdownMenuItem(text = { Text("${i + 1}. ${c.title}", maxLines = 1) }, onClick = { menu = false; onChapter(i) })
                    }
                }
            }
            IconButton(onClick = { size = (size - 2).coerceAtLeast(12) }) { Icon(Icons.Outlined.TextDecrease, stringResource(R.string.viewer_smaller_text)) }
            IconButton(onClick = { size = (size + 2).coerceAtMost(36) }) { Icon(Icons.Outlined.TextIncrease, stringResource(R.string.viewer_larger_text)) }
            IconButton(onClick = { onChapter(chapter + 1) }, enabled = chapter < book.chapters.lastIndex) {
                Icon(Icons.AutoMirrored.Outlined.NavigateNext, stringResource(R.string.viewer_next_chapter))
            }
        }
        HorizontalDivider()
        SelectionContainer {
            LazyColumn(state = list, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (chapter == 0) item {
                    Text(book.title, style = MaterialTheme.typography.headlineSmall)
                    book.author?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(current.paragraphs) { p ->
                    Text(p, fontSize = size.sp, lineHeight = (size * 1.5f).sp, fontFamily = FontFamily.Serif)
                }
            }
        }
    }
}

@Composable
internal fun ApkView(info: ApkInfo, onInstall: () -> Unit) {
    LazyColumn(contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                info.icon?.let { Image(remember(info.packageName) { it.toBitmap(144, 144).asImageBitmap() }, null, Modifier.size(64.dp)) }
                Column(Modifier.padding(start = 16.dp).weight(1f)) {
                    Text(info.label, style = MaterialTheme.typography.titleLarge)
                    Text(info.packageName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // The system installer shows its own confirmation and checks the signature.
            FilledTonalButton(onClick = onInstall, modifier = Modifier.padding(vertical = 16.dp)) { Text(stringResource(R.string.viewer_install)) }
        }
        item { Field(stringResource(R.string.viewer_apk_version), "${info.versionName.orEmpty()} (${info.versionCode})") }
        info.installedVersion?.let { item { Field(stringResource(R.string.viewer_apk_installed), it) } }
        item {
            Field(
                stringResource(R.string.viewer_apk_sdk),
                listOfNotNull(info.minSdk?.let { "min $it" }, info.targetSdk?.let { "target $it" }).joinToString(" · ").ifEmpty { "—" },
            )
        }
        item { Field(stringResource(R.string.viewer_apk_signers), info.signers.joinToString("\n").ifEmpty { stringResource(R.string.viewer_apk_unsigned) }) }
        item {
            Text(
                stringResource(R.string.viewer_apk_permissions, info.permissions.size),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
            )
        }
        items(info.permissions) { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
internal fun FontView(file: File) {
    val family = remember(file) { FontFamily(Typeface.createFromFile(file)) }
    val sample = stringResource(R.string.viewer_font_sample)
    LazyColumn(contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text("ABCDEFGHIJKLMNOPQRSTUVWXYZ\nabcdefghijklmnopqrstuvwxyz\n0123456789 .,;:!?&@€$%()", fontFamily = family, fontSize = 20.sp, lineHeight = 30.sp)
        }
        itemsIndexed(listOf(12, 16, 24, 32, 48, 64)) { _, size ->
            Column {
                Text("$size sp", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(sample, fontFamily = family, fontSize = size.sp, lineHeight = (size * 1.25f).sp)
            }
        }
    }
}
