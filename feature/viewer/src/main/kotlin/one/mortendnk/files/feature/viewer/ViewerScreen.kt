/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import kotlinx.coroutines.launch
import one.mortendnk.files.core.common.ByteFormat
import one.mortendnk.files.core.data.errors.userMessage
import one.mortendnk.files.core.designsystem.EmptyState
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsPath

/** Text larger than this is shown read-only: an editable TextField with megabytes of text is unusable. */
private const val MAX_EDIT_CHARS = 512 * 1024

fun NavGraphBuilder.viewerScreen(
    onBack: () -> Unit,
    onOpenFolder: (FsPath) -> Unit,
    onOpenProperties: (FsPath) -> Unit,
    openWith: (ViewerSource) -> Intent?,
    share: (ViewerSource) -> Intent?,
) {
    composable<ViewerRoute> { ViewerScreen(onBack, onOpenFolder, onOpenProperties, openWith, share) }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    onBack: () -> Unit,
    onOpenFolder: (FsPath) -> Unit,
    onOpenProperties: (FsPath) -> Unit,
    openWith: (ViewerSource) -> Intent?,
    share: (ViewerSource) -> Intent?,
    viewModel: ViewerViewModel = hiltViewModel(),
) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val savedText = stringResource(R.string.viewer_saved)
    LaunchedEffect(s.saved) { if (s.saved) snackbar.showSnackbar(savedText) }
    val back = { if (s.dirty) confirmLeave = true else onBack() }
    androidx.activity.compose.BackHandler(enabled = s.dirty) { confirmLeave = true }
    val current = s.siblings.getOrNull(s.siblingIndex)
    fun launch(intent: Intent?) {
        intent?.let { runCatching { context.startActivity(it) } }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(current?.name ?: s.source?.name.orEmpty(), maxLines = 1) },
                navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.viewer_back)) } },
                actions = {
                    val doc = s.text
                    if (doc != null && doc.editable && doc.text.length <= MAX_EDIT_CHARS) {
                        if (editing) {
                            IconButton(onClick = viewModel::save, enabled = s.dirty && !s.saving) { Icon(Icons.Outlined.Save, stringResource(R.string.viewer_save)) }
                        } else {
                            IconButton(onClick = { editing = true }) { Icon(Icons.Outlined.Edit, stringResource(R.string.viewer_edit)) }
                        }
                    }
                    s.source?.let { src ->
                        IconButton(onClick = { launch(share(src)) }) { Icon(Icons.Outlined.Share, stringResource(R.string.viewer_share)) }
                        IconButton(onClick = { launch(openWith(src)) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.viewer_open_with)) }
                    }
                    viewModel.path?.let { p -> IconButton(onClick = { onOpenProperties(current ?: p) }) { Icon(Icons.Outlined.Info, stringResource(R.string.viewer_properties)) } }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val error = s.error
            val source = s.source
            when {
                error != null -> EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.viewer_cannot_open), message = error.userMessage(context))
                source == null || s.kind == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> when (s.kind!!) {
                    ViewerKind.IMAGE -> ImagePager(s, source, viewModel)
                    ViewerKind.VIDEO, ViewerKind.AUDIO -> MediaPlayer(source, audio = s.kind == ViewerKind.AUDIO)
                    ViewerKind.PDF -> PdfView(source)
                    ViewerKind.TEXT -> s.text?.let { doc ->
                        TextView(doc, editing && doc.editable && doc.text.length <= MAX_EDIT_CHARS, mono = true, onEdit = viewModel::editText)
                    } ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
                    ViewerKind.TABLE -> s.text?.let { TableView(it) } ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
                    ViewerKind.ARCHIVE -> FileCard(source, s.type?.mimeType, Icons.Outlined.FolderZip) {
                        viewModel.path?.let { p ->
                            FilledTonalButton(onClick = { onOpenFolder(FsPath(FileSystemId.Archive(p), "/")) }) { Text(stringResource(R.string.viewer_open_archive)) }
                        }
                        TextButton(onClick = { launch(openWith(source)) }) { Text(stringResource(R.string.viewer_open_with)) }
                    }
                    ViewerKind.EXTERNAL -> FileCard(
                        source, s.type?.mimeType, Icons.Outlined.InsertDriveFile,
                        message = stringResource(if (s.unreadable) R.string.viewer_unreadable else R.string.viewer_no_builtin),
                    ) {
                        FilledTonalButton(onClick = { launch(openWith(source)) }) { Text(stringResource(R.string.viewer_open_with)) }
                    }
                    ViewerKind.OFFICE -> s.office?.let { OfficeView(it) { launch(openWith(source)) } }
                        ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
                    ViewerKind.EBOOK -> s.book?.let { EbookView(it, s.chapter, viewModel::openChapter) }
                        ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
                    ViewerKind.APK -> s.apk?.let { ApkView(it) { launch(openWith(source)) } }
                        ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
                    ViewerKind.FONT -> s.fontFile?.let { FontView(it) }
                        ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
                    ViewerKind.HEX -> s.hex?.let { HexView(it, source.size) }
                }
            }
        }
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.viewer_unsaved_title)) },
            text = { Text(stringResource(R.string.viewer_unsaved_message)) },
            confirmButton = { TextButton(onClick = { confirmLeave = false; onBack() }) { Text(stringResource(R.string.viewer_discard)) } },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.viewer_keep_editing)) } },
        )
    }
}

@Composable
private fun ImagePager(s: ViewerState, source: ViewerSource, viewModel: ViewerViewModel) {
    val registry = viewModel.registry
    if (s.siblings.size <= 1) {
        ZoomableImage(source)
        return
    }
    val pager = rememberPagerState(initialPage = s.siblingIndex) { s.siblings.size }
    var zoomed by remember { mutableStateOf(false) }
    LaunchedEffect(pager.currentPage) { viewModel.onPageChanged(pager.currentPage); zoomed = false }
    HorizontalPager(pager, userScrollEnabled = !zoomed, key = { s.siblings[it].serialize() }) { page ->
        val path = s.siblings[page]
        val pageSource = remember(path) { if (page == s.siblingIndex && path == viewModel.path) source else ViewerSource.Fs(path, -1, registry, writable = false) }
        ZoomableImage(pageSource) { zoomed = it }
    }
}

@Composable
private fun ZoomableImage(source: ViewerSource, onZoomedChange: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    SubcomposeAsyncImage(
        model = ImageRequest.Builder(context).data(source).size(Size(4096, 4096)).build(),
        contentDescription = source.name,
        contentScale = ContentScale.Fit,
        loading = { Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) } },
        error = { EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.viewer_cannot_decode)) },
        modifier = Modifier.fillMaxSize().zoomable(onZoomedChange),
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun MediaPlayer(source: ViewerSource, audio: Boolean) {
    val context = LocalContext.current
    val player = remember(source) {
        ExoPlayer.Builder(context).build().apply {
            val media = ProgressiveMediaSource.Factory(ViewerSourceDataSource.Factory(source))
                .createMediaSource(MediaItem.fromUri(Uri.parse("viewer://media/" + Uri.encode(source.name))))
            setMediaSource(media)
            prepare()
            playWhenReady = true
        }
    }
    // A damaged or unsupported file gives a message instead of a silent black screen. The test tag
    // tells instrumented tests (not TalkBack) when playback is ready.
    var failed by remember(player) { mutableStateOf(false) }
    var ready by remember(player) { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { failed = true }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) ready = true }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }
    if (failed) {
        EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.viewer_cannot_decode))
        return
    }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                if (audio) {
                    controllerShowTimeoutMs = 0
                    controllerHideOnTouch = false
                }
            }
        },
        modifier = Modifier.fillMaxSize().background(Color.Black).testTag(if (ready) "media-ready" else "media-loading"),
    )
}

@Composable
private fun PdfView(source: ViewerSource) {
    val context = LocalContext.current
    val doc by produceState<Result<PdfDocument>?>(null, source) {
        val result = runCatching { PdfDocument.open(context, source) }
        value = result
        awaitDispose { result.getOrNull()?.close() }
    }
    val result = doc ?: run { Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }; return }
    val pdf = result.getOrNull() ?: run { EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.viewer_cannot_decode)); return }
    val widthPx = context.resources.displayMetrics.widthPixels.coerceAtMost(2048)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).zoomable()) {
        LazyColumn(contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pdf.pageCount) { index ->
                val page by produceState<Pair<Float, Bitmap?>>(0.707f to null, index) {
                    val aspect = runCatching { pdf.aspect(index) }.getOrDefault(0.707f)
                    value = aspect to null
                    value = aspect to runCatching { pdf.render(index, widthPx) }.getOrNull()
                }
                Surface(shadowElevation = 1.dp, color = Color.White, modifier = Modifier.fillMaxWidth().aspectRatio(page.first)) {
                    page.second?.let { Image(it.asImageBitmap(), stringResource(R.string.viewer_page, index + 1), Modifier.fillMaxSize()) }
                }
            }
        }
    }
}

@Composable
private fun TextView(doc: TextDocument, editing: Boolean, mono: Boolean, onEdit: (String) -> Unit) {
    val style = TextStyle(
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        fontSize = 13.sp,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Column(Modifier.fillMaxSize()) {
        if (doc.truncated) Notice(stringResource(R.string.viewer_truncated, ByteFormat.format(ViewerViewModel.MAX_TEXT_BYTES.toLong())))
        if (editing) {
            BasicTextField(
                value = doc.text, onValueChange = onEdit, textStyle = style,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(12.dp),
            )
        } else {
            val lines = remember(doc.text) { doc.text.split('\n') }
            val gutter = lines.size.toString().length
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()), contentPadding = PaddingValues(vertical = 8.dp)) {
                    itemsIndexed(lines) { i, line ->
                        Row {
                            Text(
                                (i + 1).toString().padStart(gutter), style = style.copy(color = MaterialTheme.colorScheme.outline),
                                modifier = Modifier.padding(start = 8.dp, end = 12.dp),
                            )
                            Text(line.ifEmpty { " " }, style = style, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TableView(doc: TextDocument) {
    val rows = remember(doc.text) { Csv.parse(doc.text, maxRows = 5000) }
    RowsTable(rows, partial = doc.truncated || rows.size >= 5000)
}

@Composable
internal fun RowsTable(rows: List<List<String>>, partial: Boolean) {
    val columns = rows.maxOfOrNull { it.size } ?: 0
    Column(Modifier.fillMaxSize()) {
        if (partial) Notice(stringResource(R.string.viewer_table_partial))
        LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            itemsIndexed(rows) { i, row ->
                Row(Modifier.background(if (i == 0) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)) {
                    for (c in 0 until columns) {
                        Text(
                            row.getOrNull(c).orEmpty(), maxLines = 2, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.width(140.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HexView(bytes: ByteArray, size: Long) {
    val lines = remember(bytes) {
        (bytes.indices step 16).map { off ->
            val chunk = bytes.copyOfRange(off, minOf(off + 16, bytes.size))
            val hex = chunk.joinToString(" ") { "%02x".format(it) }.padEnd(47)
            val ascii = chunk.map { val c = it.toInt() and 0xFF; if (c in 0x20..0x7E) c.toChar() else '.' }.joinToString("")
            "%08x  %s  %s".format(off, hex, ascii)
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (size > bytes.size) Notice(stringResource(R.string.viewer_hex_partial, ByteFormat.format(bytes.size.toLong()), ByteFormat.format(size)))
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()), contentPadding = PaddingValues(8.dp)) {
                itemsIndexed(lines) { _, line -> Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp, softWrap = false) }
            }
        }
    }
}

@Composable
internal fun FileCard(
    source: ViewerSource,
    mime: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    message: String = stringResource(R.string.viewer_no_builtin),
    actions: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(source.name, style = MaterialTheme.typography.titleMedium)
        Text(
            listOfNotNull(mime, source.size.takeIf { it >= 0 }?.let(ByteFormat::format)).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        actions()
    }
}

@Composable
internal fun Notice(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

/** RFC 4180 style CSV (also TSV / semicolon), detecting the delimiter from the first line. */
object Csv {
    fun parse(text: String, maxRows: Int): List<List<String>> {
        val firstLine = text.substringBefore('\n')
        val delimiter = listOf(',', ';', '\t', '|').maxBy { d -> firstLine.count { it == d } }
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length && rows.size < maxRows) {
            val c = text[i]
            when {
                quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { field.append('"'); i++ }
                c == '"' && (quoted || field.isEmpty()) -> quoted = !quoted
                !quoted && c == delimiter -> { row.add(field.toString()); field.clear() }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row.add(field.toString()); field.clear()
                    rows.add(row); row = ArrayList()
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows
    }
}
