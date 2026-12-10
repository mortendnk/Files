/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.connections

import one.mortendnk.files.core.data.files.ArchiveSessionOptions
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Applies the user's answer to an access problem (unknown host key, untrusted certificate, archive
 * password) and remounts the file system so the next attempt uses it. Only ever called from an
 * explicit user action in a dialog that showed the fingerprint.
 */
@Singleton
class AccessResolver @Inject constructor(
    private val connections: ConnectionRepository,
    private val trust: RoomTrustStore,
    private val archives: ArchiveSessionOptions,
    private val registry: FileSystemRegistry,
) {
    /** True if [error] can be resolved by a user decision. */
    fun isResolvable(error: FsException) = error is FsException.HostKeyUnknown || error is FsException.HostKeyChanged ||
        error is FsException.CertificateUntrusted || error is FsException.PasswordRequired || error is FsException.WrongPassword

    suspend fun trust(fs: FileSystemId, error: FsException) {
        val remote = fs.remoteRoot() ?: return
        val connection = connections.get(remote.connectionId) ?: return
        val host = connection.host.lowercase()
        when (error) {
            is FsException.HostKeyUnknown -> trust.acceptHostKey(host, connection.port, error.keyType, error.fingerprint)
            is FsException.HostKeyChanged -> trust.acceptHostKey(host, connection.port, error.keyType, error.fingerprint)
            is FsException.CertificateUntrusted ->
                trust.acceptCertificate(host, connection.port, error.sha256Fingerprint, error.subject, error.notAfter)
            else -> return
        }
        registry.unmount(remote)
    }

    suspend fun archivePassword(fs: FileSystemId, password: String) {
        val archive = fs as? FileSystemId.Archive ?: return
        archives.addPassword(archive.archiveFile, password)
        registry.unmount(archive)
    }

    /** The network file system a path ultimately lives on (also for archives on a share). */
    private fun FileSystemId.remoteRoot(): FileSystemId.Remote? = when (this) {
        is FileSystemId.Remote -> this
        is FileSystemId.Archive -> archiveFile.fs.remoteRoot()
        else -> null
    }
}
