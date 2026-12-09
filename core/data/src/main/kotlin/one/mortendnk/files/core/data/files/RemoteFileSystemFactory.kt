/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.files

import one.mortendnk.files.core.data.connections.ConnectionRepository
import one.mortendnk.files.core.data.connections.RoomTrustStore
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.ftp.FtpFileSystem
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import one.mortendnk.files.core.filesystem.sftp.SftpFileSystem
import one.mortendnk.files.core.filesystem.smb.SmbFileSystem
import one.mortendnk.files.core.filesystem.webdav.WebDavFileSystem
import javax.inject.Inject

class RemoteFileSystemFactory @Inject constructor(
    private val connections: ConnectionRepository,
    private val trust: RoomTrustStore,
) : FileSystemFactory {
    override fun handles(id: FileSystemId) = id is FileSystemId.Remote

    override suspend fun create(id: FileSystemId): FileSystem {
        id as FileSystemId.Remote
        val config = connections.remoteConfig(id.connectionId) ?: throw FsException.NotFound("connection ${id.connectionId}")
        val snapshot = TrustSnapshot.load(trust, config.host.lowercase(), config.port)
        return when (config.protocol) {
            Protocol.SMB -> SmbFileSystem(id, config)
            Protocol.SFTP -> SftpFileSystem(id, config, snapshot)
            Protocol.FTP, Protocol.FTPS_EXPLICIT, Protocol.FTPS_IMPLICIT -> FtpFileSystem(id, config, snapshot)
            Protocol.WEBDAV, Protocol.WEBDAVS -> WebDavFileSystem(id, config, snapshot)
        }
    }
}
