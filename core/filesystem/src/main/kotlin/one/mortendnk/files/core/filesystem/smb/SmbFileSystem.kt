/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Rewrite of the "smb" provider of Material Files (Copyright (c) 2019 Hai Zhang), which used smbj
 * 0.11 and smbj-rpc through a java.nio.file SPI. See docs/audit/smb.md.
 */

package one.mortendnk.files.core.filesystem.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import one.mortendnk.files.core.filesystem.Capabilities
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.SpaceInfo
import one.mortendnk.files.core.filesystem.WriteMode
import one.mortendnk.files.core.filesystem.remote.ConnectionHolder
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.mapNetworkError
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * SMB 2 and 3 via smbj. SMB1 is never negotiated (smbj does not implement it).
 *
 * Path layout: "/" lists the shares (SRVSVC NetShareEnum), "/share/dir/file" addresses a file.
 *
 * Options: `signing` ("required" default, "enabled" for old NAS firmware that cannot sign),
 * `encrypt` ("true" to require SMB3 encryption), `domain`.
 */
class SmbFileSystem(
    override val id: FileSystemId,
    private val config: RemoteConfig,
) : FileSystem {

    override val capabilities = Capabilities(nativeCopy = true, atomicReplace = true)

    private class Conn(val client: SMBClient, val connection: Connection, val session: Session) : Closeable {
        val shares = ConcurrentHashMap<String, DiskShare>()
        override fun close() {
            shares.values.forEach { runCatching { it.close() } }
            runCatching { session.close() }
            runCatching { connection.close(true) }
            runCatching { client.close() }
        }
    }

    private val holder = ConnectionHolder(config.host, ::connect, { it.connection.isConnected }, ::mapError)

    private fun connect(): Conn {
        val smbConfig = SmbConfig.builder()
            .withDialects(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2, SMB2Dialect.SMB_3_0, SMB2Dialect.SMB_2_1, SMB2Dialect.SMB_2_0_2)
            // Guest and anonymous sessions have no session key, so they cannot sign: requiring
            // signing would make them impossible. They offer no integrity either way (see audit).
            .withSigningRequired(config.options["signing"] != "enabled" && config.credentials is Credentials.Password)
            .withEncryptData(config.options["encrypt"] == "true")
            .withDfsEnabled(false)
            .withTimeout(config.readTimeoutMillis.toLong(), TimeUnit.MILLISECONDS)
            .withSoTimeout(config.readTimeoutMillis.toLong(), TimeUnit.MILLISECONDS)
            .withMultiProtocolNegotiate(true)
            .build()
        val client = SMBClient(smbConfig)
        try {
            val connection = client.connect(config.host, config.port)
            val auth = when (val c = config.credentials) {
                is Credentials.Password -> AuthenticationContext(c.username, c.password.copyOf(), c.domain ?: config.options["domain"])
                Credentials.Guest -> AuthenticationContext.guest()
                Credentials.Anonymous -> AuthenticationContext.anonymous()
                else -> throw FsException.AuthenticationFailed()
            }
            val session = connection.authenticate(auth)
            return Conn(client, connection, session)
        } catch (e: Throwable) {
            runCatching { client.close() }
            throw e
        }
    }

    private fun mapError(e: Throwable): FsException = when (e) {
        is FsException -> e
        is SMBApiException -> mapStatus(e, "")
        is TransportException -> mapNetworkError(config.host, e.cause ?: e).let {
            if (it is FsException.Generic) FsException.ConnectionLost(e) else it
        }
        is SMBRuntimeException -> (e.cause as? java.io.IOException)?.let { mapNetworkError(config.host, it) }
            ?: FsException.ConnectionLost(e)
        else -> mapNetworkError(config.host, e)
    }

    private fun mapStatus(e: SMBApiException, path: String): FsException = when (e.status) {
        NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE,
        NtStatus.STATUS_BAD_NETWORK_NAME, NtStatus.STATUS_DELETE_PENDING -> FsException.NotFound(path, e)
        NtStatus.STATUS_ACCESS_DENIED, NtStatus.STATUS_SHARING_VIOLATION, NtStatus.STATUS_CANNOT_DELETE ->
            FsException.AccessDenied(path, e)
        NtStatus.STATUS_OBJECT_NAME_COLLISION -> FsException.AlreadyExists(path, e)
        NtStatus.STATUS_DIRECTORY_NOT_EMPTY -> FsException.DirectoryNotEmpty(path, e)
        NtStatus.STATUS_NOT_A_DIRECTORY -> FsException.NotADirectory(path)
        NtStatus.STATUS_FILE_IS_A_DIRECTORY -> FsException.IsADirectory(path)
        NtStatus.STATUS_DISK_FULL -> FsException.NoSpace(e)
        NtStatus.STATUS_OBJECT_NAME_INVALID -> FsException.InvalidName(path.substringAfterLast('/'))
        NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_ACCOUNT_DISABLED, NtStatus.STATUS_PASSWORD_EXPIRED -> FsException.AuthenticationFailed(e)
        NtStatus.STATUS_NETWORK_NAME_DELETED, NtStatus.STATUS_USER_SESSION_DELETED -> FsException.ConnectionLost(e)
        else -> FsException.Generic("SMB ${e.status}: ${e.message}", e)
    }

    /** "/share/a/b" -> ("share", "a\\b"); "/share" -> ("share", ""). */
    private fun split(path: String): Pair<String, String> {
        val segs = path.removePrefix("/").split('/')
        return segs.first() to segs.drop(1).joinToString("\\")
    }

    private fun Conn.share(name: String): DiskShare {
        shares[name]?.takeIf { it.isConnected }?.let { return it }
        val s = session.connectShare(name) as? DiskShare ?: throw FsException.NotADirectory("/$name")
        shares[name] = s
        return s
    }

    /** Runs [block] with the share of [path] and its share relative path. */
    private suspend fun <T> onShare(path: String, retry: Boolean = true, block: (DiskShare, String) -> T): T {
        if (path == "/") throw FsException.Unsupported("operation on the share list")
        val (shareName, rel) = split(path)
        return holder.use(retry) { c ->
            try {
                block(c.share(shareName), rel)
            } catch (e: SMBApiException) {
                throw mapStatus(e, path)
            }
        }
    }

    private fun entryOf(path: String, attributes: Long, size: Long, lastWrite: FileTime?, created: FileTime?, accessed: FileTime?): FileEntry {
        val isDir = attributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
        val isLink = attributes and FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value != 0L
        val hidden = attributes and FileAttributes.FILE_ATTRIBUTE_HIDDEN.value != 0L
        val fsPath = FsPath(id, path)
        return FileEntry(
            path = fsPath,
            type = when {
                isDir -> EntryType.DIRECTORY
                isLink -> EntryType.SYMLINK
                else -> EntryType.FILE
            },
            size = if (isDir) 0 else size,
            lastModified = lastWrite?.toEpochMillis() ?: 0,
            isHidden = hidden || fsPath.name.startsWith("."),
            targetType = if (isLink) EntryType.FILE else null,
            creationTime = created?.toEpochMillis(),
            lastAccessTime = accessed?.toEpochMillis(),
        )
    }

    override suspend fun stat(path: String, followLinks: Boolean): FileEntry {
        if (path == "/") return FileEntry(FsPath(id, "/"), EntryType.DIRECTORY, 0, 0)
        return onShare(path) { share, rel ->
            val info = share.getFileInformation(rel)
            val basic = info.basicInformation
            entryOf(path, basic.fileAttributes, info.standardInformation.endOfFile, basic.lastWriteTime, basic.creationTime, basic.lastAccessTime)
        }
    }

    override suspend fun list(path: String): List<FileEntry> {
        if (path == "/") return listShares()
        return onShare(path) { share, rel ->
            val info = share.getFileInformation(rel)
            if (!info.standardInformation.isDirectory) throw FsException.NotADirectory(path)
            share.list(rel).filter { it.fileName != "." && it.fileName != ".." }.mapNotNull { f ->
                val child = runCatching { FsPath(id, path).child(f.fileName) }.getOrNull() ?: return@mapNotNull null
                entryOf(child.path, f.fileAttributes, f.endOfFile, f.lastWriteTime, f.creationTime, f.lastAccessTime)
            }
        }
    }

    private suspend fun listShares(): List<FileEntry> = holder.use { c ->
        val transport = SMBTransportFactories.SRVSVC.getTransport(c.session)
        val shares = try {
            ServerService(transport).shares1
        } catch (e: LinkageError) {
            // smbj-rpc throws java.rmi.UnmarshalException on malformed replies; Android has no java.rmi.
            throw FsException.Unsupported("share list")
        }
        shares
            // Type 0 = disk share; hidden administrative shares end with "$".
            .filter { (it.type and 0xFFFF) == 0 && !it.netName.endsWith("$") }
            .mapNotNull { s -> runCatching { FsPath(id, "/").child(s.netName) }.getOrNull() }
            .map { FileEntry(it, EntryType.DIRECTORY, 0, 0) }
    }

    private fun openFile(share: DiskShare, rel: String, access: Set<AccessMask>, disposition: SMB2CreateDisposition): File =
        share.openFile(
            rel,
            access,
            EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            disposition,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
        )

    override suspend fun openRead(path: String, offset: Long): InputStream = onShare(path) { share, rel ->
        val file = openFile(share, rel, EnumSet.of(AccessMask.GENERIC_READ), SMB2CreateDisposition.FILE_OPEN)
        object : InputStream() {
            private var position = offset
            private val one = ByteArray(1)
            override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val n = guard(path) { file.read(b, position, off, len) }
                if (n <= 0) return -1
                position += n
                return n
            }
            override fun skip(n: Long): Long {
                position += n
                return n
            }
            override fun close() {
                runCatching { file.close() }
            }
        }
    }

    override suspend fun openWrite(path: String, mode: WriteMode): OutputStream = onShare(path, retry = false) { share, rel ->
        if (share.folderExists(rel)) throw FsException.IsADirectory(path)
        val disposition = when (mode) {
            WriteMode.CREATE_NEW -> SMB2CreateDisposition.FILE_CREATE
            WriteMode.OVERWRITE -> SMB2CreateDisposition.FILE_OVERWRITE_IF
            WriteMode.APPEND -> SMB2CreateDisposition.FILE_OPEN_IF
        }
        val file = openFile(share, rel, EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.GENERIC_READ), disposition)
        object : OutputStream() {
            private var position = if (mode == WriteMode.APPEND) guard(path) { file.length } else 0L
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                var done = 0
                while (done < len) {
                    val n = guard(path) { file.write(b, position, off + done, len - done) }.toInt()
                    if (n <= 0) throw FsException.Generic("SMB write returned $n")
                    position += n
                    done += n
                }
            }
            override fun flush() = guard(path) { file.flush() }
            override fun close() {
                try {
                    guard(path) { file.flush() }
                } finally {
                    runCatching { file.close() }
                }
            }
        }
    }

    private inline fun <T> guard(path: String, block: () -> T): T = try {
        block()
    } catch (e: SMBApiException) {
        throw mapStatus(e, path)
    } catch (e: FsException) {
        throw e
    } catch (e: Exception) {
        throw mapError(e)
    }

    override suspend fun createDirectory(path: String) {
        if (path.count { it == '/' } == 1) throw FsException.ReadOnly(path) // Shares are created on the server.
        onShare(path, retry = false) { share, rel ->
            if (share.folderExists(rel) || share.fileExists(rel)) throw FsException.AlreadyExists(path)
            share.mkdir(rel)
        }
    }

    override suspend fun delete(path: String) {
        if (path.count { it == '/' } == 1) throw FsException.ReadOnly(path)
        onShare(path, retry = false) { share, rel ->
            val info = share.getFileInformation(rel)
            if (info.standardInformation.isDirectory) share.rmdir(rel, false) else share.rm(rel)
        }
    }

    override suspend fun rename(from: String, to: String, replace: Boolean) {
        val (shareFrom, relFrom) = split(from)
        val (shareTo, relTo) = split(to)
        if (shareFrom != shareTo || relFrom.isEmpty() || relTo.isEmpty()) throw FsException.Unsupported("move between shares")
        onShare(from, retry = false) { share, _ ->
            val isDir = share.getFileInformation(relFrom).standardInformation.isDirectory
            val caseOnly = from.equals(to, ignoreCase = true) && from != to
            if (!replace && !caseOnly && (share.fileExists(relTo) || share.folderExists(relTo))) throw FsException.AlreadyExists(to)
            val entry = share.open(
                relFrom,
                EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ),
                null,
                EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE, SMB2ShareAccess.FILE_SHARE_DELETE),
                SMB2CreateDisposition.FILE_OPEN,
                if (isDir) EnumSet.of(SMB2CreateOptions.FILE_DIRECTORY_FILE) else EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
            )
            entry.use { it.rename(relTo, replace) }
        }
    }

    /** Server side copy (FSCTL_SRV_COPYCHUNK): the data never travels over the phone's network. */
    override suspend fun copyFile(from: String, to: String, replace: Boolean) {
        val (shareFrom, relFrom) = split(from)
        val (shareTo, relTo) = split(to)
        if (shareFrom != shareTo) throw FsException.Unsupported("copy between shares")
        onShare(from, retry = false) { share, _ ->
            openFile(share, relFrom, EnumSet.of(AccessMask.GENERIC_READ), SMB2CreateDisposition.FILE_OPEN).use { src ->
                val disposition = if (replace) SMB2CreateDisposition.FILE_OVERWRITE_IF else SMB2CreateDisposition.FILE_CREATE
                openFile(share, relTo, EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE), disposition).use { dst ->
                    src.remoteCopyTo(dst)
                }
            }
        }
    }

    override suspend fun setLastModified(path: String, millis: Long) = onShare(path, retry = false) { share, rel ->
        val current = share.getFileInformation(rel).basicInformation
        share.setFileInformation(
            rel,
            FileBasicInformation(
                current.creationTime,
                current.lastAccessTime,
                FileTime.ofEpochMillis(millis),
                current.changeTime,
                current.fileAttributes,
            ),
        )
    }

    override suspend fun space(path: String): SpaceInfo? = runCatching {
        onShare(path) { share, _ ->
            val v = share.shareInformation
            SpaceInfo(total = v.totalSpace, free = v.freeSpace, usable = v.callerFreeSpace)
        }
    }.getOrNull()

    override fun close() = holder.close()
}
