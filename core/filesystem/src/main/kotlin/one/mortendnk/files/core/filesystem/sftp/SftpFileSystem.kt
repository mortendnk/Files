/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Rewrite of the "sftp" provider of Material Files (Copyright (c) 2021 Hai Zhang), which used
 * sshj through a java.nio.file SPI. See docs/audit/sftp.md for what changed and why.
 */

package one.mortendnk.files.core.filesystem.sftp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.connection.ConnectionException
import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.RemoteFile
import net.schmizz.sshj.sftp.RenameFlags
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.password.PasswordFinder
import net.schmizz.sshj.userauth.password.Resource
import one.mortendnk.files.core.filesystem.Capabilities
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.PosixInfo
import one.mortendnk.files.core.filesystem.WriteMode
import one.mortendnk.files.core.filesystem.remote.ConnectionHolder
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import one.mortendnk.files.core.filesystem.remote.mapNetworkError
import one.mortendnk.files.core.security.Fingerprints
import one.mortendnk.files.core.security.TrustPolicy
import one.mortendnk.files.core.security.TrustVerdict
import java.io.Closeable
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.PublicKey
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * SFTP over sshj.
 *
 * Security: the server's host key is checked against the keys the user accepted before (trust on
 * first use, stored in Room). An unknown key fails with [FsException.HostKeyUnknown], a changed key
 * with [FsException.HostKeyChanged]; the connection is never established in either case. The UI
 * shows the fingerprint and only an explicit user decision stores it.
 */
class SftpFileSystem(
    override val id: FileSystemId,
    private val config: RemoteConfig,
    private val trust: TrustSnapshot,
) : FileSystem {
    // Loaded only when a connection is used, not on every app start (see CryptoProviders).
    init { one.mortendnk.files.core.filesystem.remote.CryptoProviders.install() }

    override val capabilities = Capabilities(
        posixPermissions = true,
        // Creating symlinks is unreliable: OpenSSH swaps SSH_FXP_SYMLINK arguments, others do not.
        symlinks = false,
        atomicReplace = false,
    )

    private class Session(val ssh: SSHClient, val sftp: SFTPClient) : Closeable {
        override fun close() {
            runCatching { sftp.close() }
            runCatching { ssh.disconnect() }
        }
    }

    /** Set by the host key verifier when it rejects a key, so the real reason reaches the UI. */
    @Volatile
    private var hostKeyProblem: FsException? = null

    private val holder = ConnectionHolder(
        host = config.host,
        connect = ::connect,
        isAlive = { it.ssh.isConnected && it.ssh.isAuthenticated },
        mapError = ::mapError,
    )

    private fun connect(): Session {
        hostKeyProblem = null
        val ssh = SSHClient(DefaultConfig())
        ssh.connectTimeout = config.connectTimeoutMillis
        ssh.timeout = config.readTimeoutMillis
        ssh.addHostKeyVerifier(object : HostKeyVerifier {
            override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
                val type = KeyType.fromKey(key).toString()
                val fingerprint = Fingerprints.sshSha256(Buffer.PlainBuffer().putPublicKey(key).compactData)
                return when (val v = TrustPolicy.verifyHostKey(trust.hostKeys, type, fingerprint)) {
                    TrustVerdict.Trusted -> true
                    TrustVerdict.Unknown -> {
                        hostKeyProblem = FsException.HostKeyUnknown(config.host, type, fingerprint); false
                    }
                    is TrustVerdict.Changed -> {
                        hostKeyProblem = FsException.HostKeyChanged(config.host, type, fingerprint, v.storedFingerprint); false
                    }
                }
            }

            // Prefer algorithms we already know a key for, so a known server is not reported as "unknown"
            // just because it offered another key type first.
            override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = trust.hostKeys.keys.toList()
        })
        try {
            ssh.connect(config.host, config.port)
            ssh.connection.keepAlive.keepAliveInterval = 30
            when (val c = config.credentials) {
                is Credentials.Password -> ssh.authPassword(c.username, c.password.copyOf())
                is Credentials.PrivateKey -> {
                    val finder = c.passphrase?.let { pass ->
                        object : PasswordFinder {
                            override fun reqPassword(resource: Resource<*>?): CharArray = pass.copyOf()
                            override fun shouldRetry(resource: Resource<*>?) = false
                        }
                    }
                    val keys = ssh.loadKeys(c.keyPem, null, finder)
                    ssh.authPublickey(c.username, keys)
                }
                else -> throw FsException.AuthenticationFailed()
            }
            val sftp = ssh.newSFTPClient()
            sftp.sftpEngine.timeoutMs = config.readTimeoutMillis
            return Session(ssh, sftp)
        } catch (e: Throwable) {
            runCatching { ssh.disconnect() }
            throw hostKeyProblem ?: e
        }
    }

    private fun mapError(e: Throwable): FsException = when (e) {
        is FsException -> e
        is UserAuthException -> FsException.AuthenticationFailed(e)
        is SFTPException -> FsException.Generic(e.message ?: "SFTP error", e) // Mapped with path below.
        is TransportException -> hostKeyProblem ?: mapNetworkError(config.host, e.cause ?: e).let {
            if (it is FsException.Generic) FsException.ConnectionLost(e) else it
        }
        is ConnectionException -> FsException.ConnectionLost(e)
        else -> mapNetworkError(config.host, e)
    }

    private fun mapSftp(path: String, e: SFTPException): FsException = when (e.statusCode) {
        Response.StatusCode.NO_SUCH_FILE, Response.StatusCode.NO_SUCH_PATH -> FsException.NotFound(path, e)
        Response.StatusCode.PERMISSION_DENIED, Response.StatusCode.WRITE_PROTECT, Response.StatusCode.CANNOT_DELETE ->
            FsException.AccessDenied(path, e)
        Response.StatusCode.FILE_ALREADY_EXISTS -> FsException.AlreadyExists(path, e)
        Response.StatusCode.DIR_NOT_EMPTY -> FsException.DirectoryNotEmpty(path, e)
        Response.StatusCode.NOT_A_DIRECTORY -> FsException.NotADirectory(path)
        Response.StatusCode.FILE_IS_A_DIRECTORY -> FsException.IsADirectory(path)
        Response.StatusCode.NO_SPACE_ON_FILESYSTEM, Response.StatusCode.QUOTA_EXCEEDED -> FsException.NoSpace(e)
        Response.StatusCode.INVALID_FILENAME -> FsException.InvalidName(path.substringAfterLast('/'))
        Response.StatusCode.OP_UNSUPPORTED -> FsException.Unsupported(e.message ?: "operation")
        Response.StatusCode.NO_CONNECTION, Response.StatusCode.CONNECITON_LOST -> FsException.ConnectionLost(e)
        // A request that was cut off by a dying transport carries no status code, only the cause.
        else -> if (e.causedByTransport()) FsException.ConnectionLost(e) else FsException.Generic(e.message ?: "SFTP error", e)
    }

    private fun Throwable.causedByTransport(): Boolean =
        generateSequence(cause) { it.cause }.take(8).any { it is TransportException || it is ConnectionException || it is java.io.IOException }

    /** Runs [block] on the SFTP session, mapping server status codes for [path]. */
    private suspend fun <T> sftp(path: String, retry: Boolean = true, block: (SFTPClient) -> T): T =
        holder.use(retry) { s ->
            try {
                block(s.sftp)
            } catch (e: SFTPException) {
                throw mapSftp(path, e)
            }
        }

    private fun entry(path: String, attrs: FileAttributes, sftp: SFTPClient?, followLinks: Boolean): FileEntry {
        val type = attrs.type.toEntryType()
        var target: String? = null
        var targetType: EntryType? = null
        var effective = attrs
        if (type == EntryType.SYMLINK && sftp != null) {
            target = runCatching { sftp.readlink(path) }.getOrNull()
            runCatching { sftp.stat(path) }.getOrNull()?.let {
                targetType = it.type.toEntryType()
                if (followLinks) effective = it
            }
        }
        val mtime = effective.mtime
        return FileEntry(
            path = FsPath(id, path),
            type = if (followLinks && targetType != null) targetType!! else type,
            size = if (effective.type == FileMode.Type.DIRECTORY) 0 else effective.size,
            lastModified = if (mtime > 0) mtime * 1000 else 0,
            symlinkTarget = target,
            targetType = targetType,
            posix = PosixInfo(mode = effective.mode.permissionsMask, uid = effective.uid, gid = effective.gid),
            lastAccessTime = effective.atime.takeIf { it > 0 }?.times(1000),
        )
    }

    override suspend fun stat(path: String, followLinks: Boolean): FileEntry = sftp(path) { s ->
        val attrs = s.lstat(path)
        entry(path, attrs, s, followLinks)
    }

    override suspend fun list(path: String): List<FileEntry> = sftp(path) { s ->
        val attrs = s.stat(path)
        if (attrs.type != FileMode.Type.DIRECTORY) throw FsException.NotADirectory(path)
        s.ls(path).filter { it.name != "." && it.name != ".." }.mapNotNull { info ->
            // Server supplied names are untrusted: a name containing "/" or ".." is dropped, not followed.
            val child = runCatching { FsPath(id, path).child(info.name) }.getOrNull() ?: return@mapNotNull null
            entry(child.path, info.attributes, s, followLinks = false)
        }
    }

    override suspend fun openRead(path: String, offset: Long): InputStream = withContext(Dispatchers.IO) {
        val session = holder.acquire()
        val file: RemoteFile = try {
            val attrs = session.sftp.stat(path)
            if (attrs.type == FileMode.Type.DIRECTORY) throw FsException.IsADirectory(path)
            session.sftp.open(path, EnumSet.of(OpenMode.READ))
        } catch (e: SFTPException) {
            throw mapSftp(path, e)
        } catch (e: Throwable) {
            throw mapError(e)
        }
        val raw = file.ReadAheadRemoteFileInputStream(16, offset)
        object : FilterInputStream(raw) {
            override fun read(): Int = guard { super.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = guard { super.read(b, off, len) }
            override fun skip(n: Long): Long = guard { super.skip(n) }
            override fun close() {
                runCatching { super.close() }
                runCatching { file.close() }
            }
        }
    }

    override suspend fun openWrite(path: String, mode: WriteMode): OutputStream = withContext(Dispatchers.IO) {
        val session = holder.acquire()
        val (file, start) = try {
            val existing = try { session.sftp.stat(path) } catch (e: SFTPException) {
                if (e.statusCode == Response.StatusCode.NO_SUCH_FILE) null else throw e
            }
            if (existing?.type == FileMode.Type.DIRECTORY) throw FsException.IsADirectory(path)
            when (mode) {
                WriteMode.CREATE_NEW -> {
                    if (existing != null) throw FsException.AlreadyExists(path)
                    session.sftp.open(path, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.EXCL)) to 0L
                }
                WriteMode.OVERWRITE -> session.sftp.open(path, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC)) to 0L
                // SSH_FXF_APPEND is ignored by several servers; write at the current end instead.
                WriteMode.APPEND -> session.sftp.open(path, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT)) to (existing?.size ?: 0L)
            }
        } catch (e: SFTPException) {
            throw mapSftp(path, e)
        } catch (e: Throwable) {
            throw mapError(e)
        }
        val raw = file.RemoteFileOutputStream(start, 16)
        object : FilterOutputStream(raw) {
            override fun write(b: Int) = guard { out.write(b) }
            // sshj sends each write as one SSH_FXP_WRITE; servers reject packets above their limit
            // (OpenSSH and MINA both cap the data length), so split into safe chunks.
            override fun write(b: ByteArray, off: Int, len: Int) = guard {
                var pos = off
                val end = off + len
                while (pos < end) {
                    val n = minOf(WRITE_CHUNK, end - pos)
                    out.write(b, pos, n)
                    pos += n
                }
            }
            override fun flush() = guard { out.flush() }
            override fun close() {
                try {
                    guard { out.close() }
                } finally {
                    runCatching { file.close() }
                }
            }
        }
    }

    private companion object {
        const val WRITE_CHUNK = 32 * 1024
    }

    private inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: SFTPException) {
        throw mapSftp("", e)
    } catch (e: FsException) {
        throw e
    } catch (e: Throwable) {
        throw mapError(e)
    }

    override suspend fun createDirectory(path: String) = sftp(path, retry = false) { s ->
        if (s.statExistenceOrNull(path) != null) throw FsException.AlreadyExists(path)
        s.mkdir(path)
    }

    override suspend fun delete(path: String) = sftp(path, retry = false) { s ->
        val attrs = s.lstat(path)
        if (attrs.type == FileMode.Type.DIRECTORY) {
            try {
                s.rmdir(path)
            } catch (e: SFTPException) {
                // SFTP v3 servers answer a non-empty rmdir with a generic FAILURE.
                if (e.statusCode == Response.StatusCode.FAILURE && s.ls(path).any { it.name != "." && it.name != ".." }) {
                    throw FsException.DirectoryNotEmpty(path, e)
                }
                throw e
            }
        } else {
            s.rm(path)
        }
    }

    override suspend fun rename(from: String, to: String, replace: Boolean) = sftp(from, retry = false) { s ->
        s.lstat(from)
        val sameIgnoringCase = from.equals(to, ignoreCase = true) && from != to
        val target = s.statExistenceOrNull(to)
        if (target != null && !sameIgnoringCase) {
            if (!replace) throw FsException.AlreadyExists(to)
            if (target.type == FileMode.Type.DIRECTORY) throw FsException.IsADirectory(to)
            val engine = s.sftpEngine
            if (engine.supportsServerExtension("posix-rename", "openssh.com")) {
                engine.request(engine.newExtendedRequest("posix-rename@openssh.com").putString(from).putString(to))
                    .retrieve(engine.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                    .ensureStatusPacketIsOK()
                return@sftp
            }
            if (s.version() >= 5) {
                s.rename(from, to, setOf(RenameFlags.OVERWRITE, RenameFlags.ATOMIC))
                return@sftp
            }
            // Last resort for old servers: move the target aside, rename, then drop the old target.
            val aside = to.substringBeforeLast('/') + "/.files-replace-" + System.nanoTime()
            s.rename(to, aside)
            try {
                s.rename(from, to)
            } catch (e: Throwable) {
                runCatching { s.rename(aside, to) }
                throw e
            }
            runCatching { s.rm(aside) }
            return@sftp
        }
        s.rename(from, to)
    }

    override suspend fun setLastModified(path: String, millis: Long) = sftp(path, retry = false) { s ->
        val atime = s.stat(path).atime
        s.setattr(path, FileAttributes.Builder().withAtimeMtime(atime, millis / 1000).build())
    }

    override suspend fun setPermissions(path: String, mode: Int) = sftp(path, retry = false) { s ->
        s.chmod(path, mode and 0xFFF)
    }

    override fun close() = holder.close()

    private fun SFTPClient.statExistenceOrNull(path: String): FileAttributes? = statExistence(path)

    private fun FileMode.Type.toEntryType(): EntryType = when (this) {
        FileMode.Type.REGULAR -> EntryType.FILE
        FileMode.Type.DIRECTORY -> EntryType.DIRECTORY
        FileMode.Type.SYMLINK -> EntryType.SYMLINK
        else -> EntryType.OTHER
    }
}
