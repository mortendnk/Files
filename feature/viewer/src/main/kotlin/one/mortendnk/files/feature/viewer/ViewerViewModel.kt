/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.filesystem.FileCategory
import one.mortendnk.files.core.filesystem.FileOperations
import one.mortendnk.files.core.filesystem.FileType
import one.mortendnk.files.core.filesystem.FileTypes
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import javax.inject.Inject

/** Opens [path] (a serialized FsPath) or [uri] (a content:// URI from another app). */
@Serializable
data class ViewerRoute(val path: String? = null, val uri: String? = null)

enum class ViewerKind { IMAGE, VIDEO, AUDIO, PDF, TEXT, TABLE, ARCHIVE, OFFICE, EBOOK, APK, FONT, EXTERNAL, HEX }

data class TextDocument(
    val text: String,
    val charset: Charset,
    /** True if only the beginning was loaded (file too large to edit). */
    val truncated: Boolean,
    val editable: Boolean,
)

data class ViewerState(
    val source: ViewerSource? = null,
    val type: FileType? = null,
    val kind: ViewerKind? = null,
    val error: FsException? = null,
    val text: TextDocument? = null,
    val hex: ByteArray? = null,
    /** Images in the same folder, for swiping. */
    val siblings: List<FsPath> = emptyList(),
    val siblingIndex: Int = 0,
    val saving: Boolean = false,
    val dirty: Boolean = false,
    val saved: Boolean = false,
    val office: OfficeContent? = null,
    val book: EpubBook? = null,
    val chapter: Int = 0,
    val apk: ApkInfo? = null,
    val fontFile: java.io.File? = null,
    /** The special viewer could not read the file; it is shown as a plain file card instead. */
    val unreadable: Boolean = false,
)

@HiltViewModel
class ViewerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    val registry: FileSystemRegistry,
    private val operations: FileOperations,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<ViewerRoute>()
    private val _state = MutableStateFlow(ViewerState())
    val state: StateFlow<ViewerState> = _state.asStateFlow()

    val path: FsPath? = route.path?.let { runCatching { FsPath.parse(it) }.getOrNull() }

    init { load() }

    private fun load() = viewModelScope.launch {
        try {
            val source = withContext(Dispatchers.IO) { createSource() }
            val head = withContext(Dispatchers.IO) { runCatching { source.open().use { it.readAtMost(HEAD_BYTES) } }.getOrNull() }
            val type = FileTypes.detect(source.name, head)
            val kind = kindOf(type, head)
            _state.update { it.copy(source = source, type = type, kind = kind) }
            when (kind) {
                ViewerKind.TEXT, ViewerKind.TABLE -> loadText(source)
                ViewerKind.HEX, ViewerKind.EXTERNAL -> _state.update { it.copy(hex = head?.copyOf(minOf(head.size, HEX_BYTES))) }
                ViewerKind.IMAGE -> loadSiblings()
                ViewerKind.OFFICE -> loadSpecial { it.copy(office = OfficeText.extract(source.name, source.open())) }
                ViewerKind.EBOOK -> loadSpecial { it.copy(book = Epub.parse(source.open())) }
                ViewerKind.APK -> loadSpecial {
                    val (file, temp) = CacheCopy.fileFor(context, source, ".apk")
                    try { it.copy(apk = Packages.read(context, file)) } finally { if (temp) file.delete() }
                }
                ViewerKind.FONT -> loadSpecial {
                    val (file, temp) = CacheCopy.fileFor(context, source, "." + source.name.substringAfterLast('.', "ttf"))
                    if (temp) tempFiles += file
                    // Fails for formats Android cannot load (e.g. WOFF) and damaged files; then the
                    // "could not be read" card is shown. createFromFile alone silently falls back to
                    // the default font, so the file is parsed explicitly first.
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        android.graphics.fonts.Font.Builder(file).build()
                    } else {
                        check(android.graphics.Typeface.createFromFile(file) != android.graphics.Typeface.DEFAULT)
                    }
                    it.copy(fontFile = file)
                }
                else -> Unit
            }
        } catch (e: FsException) {
            _state.update { it.copy(error = e) }
        } catch (e: Exception) {
            _state.update { it.copy(error = FsException.Generic(e.message ?: "", e)) }
        }
    }

    private suspend fun createSource(): ViewerSource {
        path?.let { p ->
            val fs = registry.get(p.fs)
            val entry = fs.stat(p.path)
            if (entry.isDirectory) throw FsException.IsADirectory(p.path)
            return ViewerSource.Fs(p, entry.size, registry, writable = !fs.capabilities.readOnly)
        }
        val uri = route.uri?.let(Uri::parse) ?: throw FsException.NotFound("")
        return ViewerSource.Content(uri, context.contentResolver)
    }

    private fun kindOf(type: FileType, head: ByteArray?): ViewerKind = when (type.category) {
        FileCategory.IMAGE, FileCategory.RAW_IMAGE -> ViewerKind.IMAGE
        FileCategory.VIDEO -> ViewerKind.VIDEO
        FileCategory.AUDIO -> ViewerKind.AUDIO
        FileCategory.PDF -> ViewerKind.PDF
        FileCategory.TEXT, FileCategory.CODE, FileCategory.MARKDOWN, FileCategory.STRUCTURED -> ViewerKind.TEXT
        FileCategory.TABLE -> ViewerKind.TABLE
        FileCategory.ARCHIVE -> ViewerKind.ARCHIVE
        FileCategory.OFFICE_DOCUMENT, FileCategory.OFFICE_SPREADSHEET, FileCategory.OFFICE_PRESENTATION ->
            if (type.mimeType.contains("openxmlformats") || type.mimeType.contains("opendocument")) ViewerKind.OFFICE else ViewerKind.EXTERNAL
        FileCategory.EBOOK -> if (type.mimeType == "application/epub+zip") ViewerKind.EBOOK else ViewerKind.EXTERNAL
        // Split bundles (APKS/XAPK) are ZIPs of APKs: browsed like an archive, each APK inside shows its info.
        FileCategory.APK -> if (type.mimeType == "application/vnd.android.package-archive") ViewerKind.APK else ViewerKind.ARCHIVE
        FileCategory.FONT -> ViewerKind.FONT
        FileCategory.OTHER -> if (head != null && looksLikeText(head)) ViewerKind.TEXT else ViewerKind.HEX
        else -> ViewerKind.EXTERNAL
    }

    private suspend fun loadText(source: ViewerSource) {
        val doc = withContext(Dispatchers.IO) {
            val bytes = source.open().use { it.readAtMost(MAX_TEXT_BYTES + 1) }
            val truncated = bytes.size > MAX_TEXT_BYTES
            val data = if (truncated) bytes.copyOf(MAX_TEXT_BYTES) else bytes
            val (text, charset) = decode(data, truncated)
            TextDocument(text, charset, truncated, editable = !truncated && source.writable && source is ViewerSource.Fs)
        }
        _state.update { it.copy(text = doc) }
    }

    private val tempFiles = ArrayList<java.io.File>()

    /** Loads a type-specific model on IO; a broken or hostile file falls back to the file card. */
    private suspend fun loadSpecial(block: (ViewerState) -> ViewerState) {
        val current = _state.value
        val next = withContext(Dispatchers.IO) { runCatching { block(current) } }
        next.onSuccess { n -> _state.update { n } }
            .onFailure { _state.update { it.copy(kind = ViewerKind.EXTERNAL, unreadable = true) } }
    }

    fun openChapter(index: Int) = _state.update { s ->
        s.copy(chapter = index.coerceIn(0, (s.book?.chapters?.size ?: 1) - 1))
    }

    override fun onCleared() {
        tempFiles.forEach { it.delete() }
    }

    private fun loadSiblings() = viewModelScope.launch {
        val p = path ?: return@launch
        val parent = p.parent ?: return@launch
        val images = runCatching {
            registry.get(p.fs).list(parent.path)
                .filter { it.isFile && FileTypes.fromName(it.name).category == FileCategory.IMAGE && !it.isHidden }
                .sortedBy { it.name.lowercase() }
                .map { it.path }
        }.getOrNull() ?: return@launch
        val index = images.indexOf(p)
        if (index >= 0) _state.update { it.copy(siblings = images, siblingIndex = index) }
    }

    fun onPageChanged(index: Int) = _state.update { it.copy(siblingIndex = index) }

    fun editText(text: String) = _state.update { s ->
        s.copy(text = s.text?.copy(text = text), dirty = true, saved = false)
    }

    fun save() {
        val p = path ?: return
        val doc = _state.value.text ?: return
        if (!doc.editable) return
        viewModelScope.launch {
            _state.update { it.copy(saving = true) }
            try {
                operations.writeAtomically(p, doc.text.toByteArray(doc.charset))
                _state.update { it.copy(saving = false, dirty = false, saved = true) }
            } catch (e: FsException) {
                _state.update { it.copy(saving = false, error = e) }
            }
        }
    }

    companion object {
        const val HEAD_BYTES = 64 * 1024
        const val HEX_BYTES = 16 * 1024
        const val MAX_TEXT_BYTES = 4 * 1024 * 1024

        fun java.io.InputStream.readAtMost(max: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (out.size() < max) {
                val n = read(buf, 0, minOf(buf.size, max - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        /** BOM first, then strict UTF-8, then Latin-1 (which never fails). */
        fun decode(bytes: ByteArray, truncated: Boolean = false): Pair<String, Charset> {
            fun startsWith(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
            return when {
                startsWith(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8) to Charsets.UTF_8
                startsWith(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE) to Charsets.UTF_16LE
                startsWith(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE) to Charsets.UTF_16BE
                else -> try {
                    Charsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes)).toString() to Charsets.UTF_8
                } catch (e: CharacterCodingException) {
                    if (!truncated) return String(bytes, Charsets.ISO_8859_1) to Charsets.ISO_8859_1
                    // A truncated buffer may end inside a multi-byte sequence; retry without the tail.
                    val trimmed = bytes.copyOf(maxOf(0, bytes.size - 3))
                    runCatching {
                        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(trimmed)).toString() to Charsets.UTF_8
                    }.getOrElse { String(bytes, Charsets.ISO_8859_1) to Charsets.ISO_8859_1 }
                }
            }
        }

        /** No NUL bytes and mostly printable: treat unknown files as text. */
        fun looksLikeText(head: ByteArray): Boolean {
            if (head.isEmpty()) return true
            val sample = head.copyOf(minOf(head.size, 8192))
            if (sample.any { it == 0.toByte() }) return false
            val control = sample.count { val b = it.toInt() and 0xFF; b < 0x20 && b != 9 && b != 10 && b != 13 && b != 12 }
            return control * 100 / sample.size < 2
        }
    }
}
