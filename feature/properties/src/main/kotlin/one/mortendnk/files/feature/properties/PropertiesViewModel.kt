/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.properties

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileType
import one.mortendnk.files.core.filesystem.FileTypes
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import java.security.MessageDigest
import javax.inject.Inject

@Serializable
data class PropertiesRoute(val path: String)

enum class HashAlgorithm(val javaName: String, val label: String) {
    MD5("MD5", "MD5"), SHA1("SHA-1", "SHA-1"), SHA256("SHA-256", "SHA-256"), SHA512("SHA-512", "SHA-512")
}

data class FolderStats(val files: Long = 0, val folders: Long = 0, val bytes: Long = 0, val done: Boolean = false, val errors: Int = 0)

sealed interface HashState {
    data object Idle : HashState
    data class Running(val progress: Float) : HashState
    data class Done(val values: Map<HashAlgorithm, String>) : HashState
    data class Failed(val error: FsException) : HashState
}

data class PropertiesState(
    val path: FsPath,
    val entry: FileEntry? = null,
    val type: FileType? = null,
    val error: FsException? = null,
    val folder: FolderStats? = null,
    val hashes: HashState = HashState.Idle,
    val canChmod: Boolean = false,
    val compareInput: String = "",
)

@HiltViewModel
class PropertiesViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val registry: FileSystemRegistry,
) : ViewModel() {
    private val path = FsPath.parse(savedStateHandle.toRoute<PropertiesRoute>().path)
    private val _state = MutableStateFlow(PropertiesState(path))
    val state: StateFlow<PropertiesState> = _state.asStateFlow()
    private var hashJob: Job? = null

    init { load() }

    private fun load() = viewModelScope.launch {
        try {
            val fs = registry.get(path.fs)
            val entry = fs.stat(path.path, followLinks = false)
            val target = if (entry.type == EntryType.SYMLINK) runCatching { fs.stat(path.path) }.getOrNull() else null
            val effective = target ?: entry
            val head = if (effective.isFile) readHead(fs) else null
            _state.update {
                it.copy(
                    entry = entry.copy(targetType = target?.type ?: entry.targetType),
                    type = if (effective.isDirectory) null else FileTypes.detect(entry.name, head),
                    canChmod = fs.capabilities.posixPermissions && entry.posix != null && !fs.capabilities.readOnly,
                )
            }
            if (effective.isDirectory) countFolder(fs)
        } catch (e: FsException) {
            _state.update { it.copy(error = e) }
        }
    }

    private suspend fun readHead(fs: FileSystem): ByteArray? = runCatching {
        withContext(Dispatchers.IO) {
            fs.openRead(path.path).use { input ->
                val buf = ByteArray(64)
                var n = 0
                while (n < buf.size) {
                    val r = input.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                }
                buf.copyOf(n)
            }
        }
    }.getOrNull()

    /** Walks the folder without following symlinks, updating the counts as it goes. */
    private suspend fun countFolder(fs: FileSystem) = withContext(Dispatchers.IO) {
        var stats = FolderStats()
        val stack = ArrayDeque<String>().apply { add(path.path) }
        var lastPublish = 0L
        while (stack.isNotEmpty()) {
            ensureActive()
            val dir = stack.removeLast()
            val children = try {
                fs.list(dir)
            } catch (e: FsException) {
                stats = stats.copy(errors = stats.errors + 1)
                continue
            }
            for (c in children) {
                stats = when (c.type) {
                    EntryType.DIRECTORY -> { stack.add(c.path.path); stats.copy(folders = stats.folders + 1) }
                    else -> stats.copy(files = stats.files + 1, bytes = stats.bytes + c.size)
                }
            }
            val now = System.currentTimeMillis()
            if (now - lastPublish > 150) {
                lastPublish = now
                val s = stats
                _state.update { it.copy(folder = s) }
            }
        }
        val s = stats.copy(done = true)
        _state.update { it.copy(folder = s) }
    }

    fun computeHashes() {
        if (hashJob?.isActive == true) return
        hashJob = viewModelScope.launch {
            _state.update { it.copy(hashes = HashState.Running(0f)) }
            try {
                val fs = registry.get(path.fs)
                val size = _state.value.entry?.size ?: 0
                val digests = HashAlgorithm.entries.associateWith { MessageDigest.getInstance(it.javaName) }
                withContext(Dispatchers.IO) {
                    fs.openRead(path.path).use { input ->
                        val buf = ByteArray(256 * 1024)
                        var total = 0L
                        var lastPublish = 0L
                        while (true) {
                            ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            digests.values.forEach { it.update(buf, 0, n) }
                            total += n
                            val now = System.currentTimeMillis()
                            if (size > 0 && now - lastPublish > 100) {
                                lastPublish = now
                                val p = (total.toFloat() / size).coerceIn(0f, 1f)
                                _state.update { it.copy(hashes = HashState.Running(p)) }
                            }
                        }
                    }
                }
                val values = digests.mapValues { (_, d) -> d.digest().joinToString("") { "%02x".format(it) } }
                _state.update { it.copy(hashes = HashState.Done(values)) }
            } catch (e: FsException) {
                _state.update { it.copy(hashes = HashState.Failed(e)) }
            }
        }
    }

    fun setCompareInput(text: String) = _state.update { it.copy(compareInput = text) }

    /** Which algorithm, if any, produced the hash the user pasted. */
    fun matchingAlgorithm(): HashAlgorithm? {
        val s = _state.value
        val input = s.compareInput.trim().lowercase()
        if (input.isEmpty()) return null
        return (s.hashes as? HashState.Done)?.values?.entries?.firstOrNull { it.value == input }?.key
    }

    fun setMode(mode: Int) = viewModelScope.launch {
        try {
            val fs = registry.get(path.fs)
            fs.setPermissions(path.path, mode)
            val entry = fs.stat(path.path, followLinks = false)
            _state.update { it.copy(entry = entry) }
        } catch (e: FsException) {
            _state.update { it.copy(error = e) }
        }
    }
}
