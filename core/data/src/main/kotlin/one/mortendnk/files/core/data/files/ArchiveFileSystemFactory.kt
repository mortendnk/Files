/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.files

import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.archive.ArchiveFileSystem
import one.mortendnk.files.core.filesystem.archive.LibArchiveBackend
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Passwords and name encodings the user entered for archives in this app session. Kept in memory
 * only; they are gone when the process ends.
 */
@Singleton
class ArchiveSessionOptions @Inject constructor() {
    private val passwords = ConcurrentHashMap<FsPath, List<String>>()
    private val charsets = ConcurrentHashMap<FsPath, Charset>()

    fun passwords(archive: FsPath): List<String> = passwords[archive].orEmpty()
    fun addPassword(archive: FsPath, password: String) {
        passwords[archive] = passwords(archive) + password
    }
    fun charset(archive: FsPath): Charset = charsets[archive] ?: Charsets.UTF_8
    fun setCharset(archive: FsPath, charset: Charset) {
        charsets[archive] = charset
    }
}

class ArchiveFileSystemFactory @Inject constructor(
    // Provider breaks the cycle registry -> factories -> registry.
    private val registry: Provider<FileSystemRegistry>,
    private val options: ArchiveSessionOptions,
) : FileSystemFactory {
    override fun handles(id: FileSystemId) = id is FileSystemId.Archive

    override suspend fun create(id: FileSystemId): FileSystem {
        id as FileSystemId.Archive
        val file = id.archiveFile
        return ArchiveFileSystem(
            id = id,
            openSource = { registry.get().get(file.fs).openSeekable(file.path) },
            backend = LibArchiveBackend,
            passwords = options.passwords(file),
            charset = options.charset(file),
        )
    }
}
