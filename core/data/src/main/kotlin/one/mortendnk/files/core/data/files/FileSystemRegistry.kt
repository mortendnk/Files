/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.files

import android.content.Context
import android.media.MediaScannerConnection
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FileSystemResolver
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.local.LocalChangeListener
import one.mortendnk.files.core.filesystem.local.LocalFileSystem
import javax.inject.Inject
import javax.inject.Singleton

/** Creates file systems for ids that are not always mounted (remote, archive, root, SAF). */
interface FileSystemFactory {
    fun handles(id: FileSystemId): Boolean
    suspend fun create(id: FileSystemId): FileSystem
}

/**
 * Central place that hands out mounted file systems. Local storage is always mounted; other file
 * systems are created on first use by a [FileSystemFactory] and cached until [unmount].
 */
@Singleton
class FileSystemRegistry @Inject constructor(
    @ApplicationContext private val context: Context,
    private val factories: Set<@JvmSuppressWildcards FileSystemFactory>,
) : FileSystemResolver {

    /** Tells MediaStore about local changes so that gallery and other apps see them. */
    private val mediaScanner = LocalChangeListener { paths ->
        val scannable = paths.filter { it.startsWith("/storage/") }
        if (scannable.isNotEmpty()) {
            MediaScannerConnection.scanFile(context, scannable.toTypedArray(), null, null)
        }
    }

    val local: LocalFileSystem = LocalFileSystem(mediaScanner)

    private val mounted = HashMap<FileSystemId, FileSystem>()
    private val mutex = Mutex()

    override suspend fun get(id: FileSystemId): FileSystem {
        if (id == FileSystemId.Local) return local
        return mutex.withLock {
            mounted[id] ?: run {
                val factory = factories.firstOrNull { it.handles(id) }
                    ?: throw FsException.Unsupported("file system $id")
                factory.create(id).also { mounted[id] = it }
            }
        }
    }

    /** Closes and forgets a mounted file system, e.g. after its connection settings changed. */
    suspend fun unmount(id: FileSystemId) {
        val fs = mutex.withLock { mounted.remove(id) }
        runCatching { fs?.close() }
        // Archives mounted from inside the unmounted file system become invalid as well.
        val nested = mutex.withLock {
            mounted.keys.filter { it is FileSystemId.Archive && it.archiveFile.fs == id }
        }
        nested.forEach { unmount(it) }
    }

    suspend fun unmountAll() {
        val all = mutex.withLock { mounted.keys.toList() }
        all.forEach { unmount(it) }
    }
}
