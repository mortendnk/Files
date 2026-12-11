/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Rewrite of the "ftp" provider of Material Files (Copyright (c) 2022 Hai Zhang), which used
 * commons-net through a java.nio.file SPI. See docs/audit/ftp.md.
 */

package one.mortendnk.files.core.filesystem.ftp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.TofuTrustManager
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import one.mortendnk.files.core.filesystem.remote.mapNetworkError
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPConnectionClosedException
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.Closeable
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLException

/**
 * FTP, explicit FTPS (AUTH TLS) and implicit FTPS. Client only.
 *
 * FTP has one command channel per connection and cannot multiplex, so metadata operations share one
 * connection guarded by a mutex, while every open stream gets its own short-lived connection.
 *
 * Options: `passive` ("true" default), `encoding` (default UTF-8; servers without UTF8 support need
 * e.g. "windows-1252").
 */
class FtpFileSystem(
    override val id: FileSystemId,
    private val config: RemoteConfig,
    private val trust: TrustSnapshot,
) : FileSystem {

    private val secure = config.protocol == Protocol.FTPS_EXPLICIT || config.protocol == Protocol.FTPS_IMPLICIT
    private val passive = config.options["passive"]?.toBooleanStrictOrNull() ?: true
    private val encoding = config.options["encoding"] ?: "UTF-8"

    override val capabilities = Capabilities(posixPermissions = false, atomicReplace = false)

    private class Conn(val client: FTPClient, val tm: TofuTrustManager?, val features: Set<String>) : Closeable {
        fun has(feature: String) = feature in features
        override fun close() {
            runCatching { if (client.isConnected) client.logout() }
            runCatching { client.disconnect() }
        }
    }

    @Volatile
    private var lastTlsProblem: FsException? = null

    private val holder = ConnectionHolder(config.host, ::connect, { it.client.isConnected }, ::mapError)
    private val commandLock = Mutex()

    private fun connect(): Conn {
        val tm = if (secure) TofuTrustManager(config.host, trust.certificateSha256) else null
        val client: FTPClient = if (secure) {
            FTPSClient("TLS", config.protocol == Protocol.FTPS_IMPLICIT).apply {
                trustManager = tm
                // Hostname verification by the platform; a certificate the user pinned bypasses it (see TofuTrustManager).
                isEndpointCheckingEnabled = true
            }
        } else {
            FTPClient()
        }
        client.controlEncoding = encoding
        client.connectTimeout = config.connectTimeoutMillis
        client.defaultTimeout = config.readTimeoutMillis
        client.setDataTimeout(Duration.ofMillis(config.readTimeoutMillis.toLong()))
        client.setControlKeepAliveTimeout(Duration.ofSeconds(60))
        client.isStrictReplyParsing = false
        try {
            client.connect(config.host, config.port)
            client.soTimeout = config.readTimeoutMillis
            if (!FTPReply.isPositiveCompletion(client.replyCode)) throw FsException.HostUnreachable(config.host)
            if (client is FTPSClient) {
                client.execPBSZ(0)
                client.execPROT("P")
            }
            val (user, pass) = when (val c = config.credentials) {
                is Credentials.Password -> c.username to String(c.password)
                Credentials.Anonymous -> "anonymous" to "anonymous@"
                else -> throw FsException.AuthenticationFailed()
            }
            if (!client.login(user, pass)) throw FsException.AuthenticationFailed()
            val features = if (client.features()) {
                client.replyStrings.drop(1).map { it.trim().substringBefore(' ').uppercase(Locale.ROOT) }.toSet()
            } else {
                emptySet()
            }
            if ("UTF8" in features && encoding.equals("UTF-8", true)) client.sendCommand("OPTS UTF8 ON")
            client.setFileType(FTP.BINARY_FILE_TYPE)
            if (passive) client.enterLocalPassiveMode() else client.enterLocalActiveMode()
            return Conn(client, tm, features)
        } catch (e: Throwable) {
            runCatching { client.disconnect() }
            lastTlsProblem = tm?.problem
            throw tm?.problem ?: e
        }
    }

    private fun mapError(e: Throwable): FsException = when (e) {
        is FsException -> e
        is FTPConnectionClosedException -> FsException.ConnectionLost(e)
        is SSLException -> lastTlsProblem ?: FsException.Generic("TLS: ${e.message}", e)
        else -> mapNetworkError(config.host, e)
    }

    /** Runs metadata commands one at a time on the shared connection. */
    private suspend fun <T> cmd(retry: Boolean = true, block: (Conn) -> T): T =
        commandLock.withLock { holder.use(retry, block) }

    /** Maps a failed reply for [path] onto an [FsException]. */
    private fun fail(conn: Conn, path: String): Nothing {
        val code = conn.client.replyCode
        val text = conn.client.replyString.orEmpty()
        throw when {
            code == 421 -> FsException.ConnectionLost()
            code == 530 -> FsException.AccessDenied(path)
            code == 552 -> FsException.NoSpace()
            code == 553 -> FsException.InvalidName(path.substringAfterLast('/'))
            code == 550 && text.contains("exist", true) && text.contains("not", true) -> FsException.NotFound(path)
            code == 550 && text.contains("no such", true) -> FsException.NotFound(path)
            code == 550 && text.contains("not found", true) -> FsException.NotFound(path)
            code == 550 && text.contains("permission", true) -> FsException.AccessDenied(path)
            code == 550 && text.contains("denied", true) -> FsException.AccessDenied(path)
            else -> FsException.Generic("FTP $code: ${text.trim()}")
        }
    }

    private fun findEntry(conn: Conn, path: String): FTPFile? {
        if (path == "/") return FTPFile().apply { type = FTPFile.DIRECTORY_TYPE; name = "/" }
        val parent = path.substringBeforeLast('/').ifEmpty { "/" }
        val name = path.substringAfterLast('/')
        // Some servers expand wildcards ("?", "*", "[") or decode "%xx" in MLST arguments and then
        // describe a different entry. Trust MLST only for plain names whose answer names our file.
        if (conn.has("MLST") && name.none { it in "?*[]%#" }) {
            val f = conn.client.mlistFile(path)
            if (f != null && (f.name == path || f.name == name || f.name?.endsWith("/$name") == true)) return f
            if (f == null && conn.client.replyCode in 500..559) return null
        }
        return listRaw(conn, parent)?.firstOrNull { it.name == name }
    }

    private fun listRaw(conn: Conn, path: String): Array<FTPFile>? {
        val files = if (conn.has("MLST")) conn.client.mlistDir(path) else {
            // LIST interprets arguments starting with "-" as options; our paths always start with "/".
            conn.client.changeWorkingDirectory(path).let { ok -> if (!ok) return null }
            // Without "-a" many servers (vsftpd, ProFTPD) leave out dot files, including our own
            // ".files-partial-…" temp files. A server that rejects the option gets a plain LIST.
            conn.client.listHiddenFiles = true
            val all = conn.client.listFiles()
            if (all.isEmpty() && !FTPReply.isPositiveCompletion(conn.client.replyCode)) {
                conn.client.listHiddenFiles = false
                conn.client.listFiles()
            } else {
                all
            }
        }
        if (!FTPReply.isPositiveCompletion(conn.client.replyCode) && files.isEmpty()) return null
        return files
    }

    private fun toEntry(path: String, f: FTPFile): FileEntry {
        val type = when {
            f.isDirectory -> EntryType.DIRECTORY
            f.isSymbolicLink -> EntryType.SYMLINK
            f.isFile -> EntryType.FILE
            else -> EntryType.OTHER
        }
        var mode = 0
        if (f.hasPermission(FTPFile.USER_ACCESS, FTPFile.READ_PERMISSION)) mode = mode or 0x100
        if (f.hasPermission(FTPFile.USER_ACCESS, FTPFile.WRITE_PERMISSION)) mode = mode or 0x80
        if (f.hasPermission(FTPFile.USER_ACCESS, FTPFile.EXECUTE_PERMISSION)) mode = mode or 0x40
        return FileEntry(
            path = FsPath(id, path),
            type = type,
            size = if (type == EntryType.DIRECTORY) 0 else f.size.coerceAtLeast(0),
            lastModified = f.timestamp?.timeInMillis ?: 0,
            symlinkTarget = f.link,
            posix = if (mode != 0) PosixInfo(mode, owner = f.user, group = f.group) else null,
        )
    }

    override suspend fun stat(path: String, followLinks: Boolean): FileEntry = cmd { c ->
        val f = findEntry(c, path) ?: throw FsException.NotFound(path)
        toEntry(path, f)
    }

    override suspend fun list(path: String): List<FileEntry> = cmd { c ->
        val self = findEntry(c, path) ?: throw FsException.NotFound(path)
        if (!self.isDirectory) throw FsException.NotADirectory(path)
        val files = listRaw(c, path) ?: fail(c, path)
        files.filter { it.name != "." && it.name != ".." }
            .mapNotNull { f ->
                // Names from the server are untrusted: anything with "/" or ".." is dropped.
                if (f.name.isNullOrEmpty()) return@mapNotNull null
                val child = runCatching { FsPath(id, path).child(f.name) }.getOrNull() ?: return@mapNotNull null
                toEntry(child.path, f)
            }
    }

    /** A dedicated connection for one data transfer, closed together with the stream. */
    private suspend fun <S> transfer(path: String, open: (Conn) -> S?): Pair<Conn, S> = withContext(Dispatchers.IO) {
        val conn = try { connect() } catch (e: Throwable) { throw mapError(e) }
        try {
            val stream = open(conn) ?: fail(conn, path)
            conn to stream
        } catch (e: Throwable) {
            conn.close()
            throw mapError(e)
        }
    }

    override suspend fun openRead(path: String, offset: Long): InputStream {
        val entry = stat(path)
        if (entry.isDirectory) throw FsException.IsADirectory(path)
        val (conn, raw) = transfer(path) { c ->
            if (offset > 0) c.client.restartOffset = offset
            c.client.retrieveFileStream(path)
        }
        // FTP marks the end of a download only by closing the data connection, which a dying server
        // does too. So the end of the stream is checked: the expected size must have arrived and
        // the server must confirm the transfer (226), or the read fails instead of a silently
        // truncated file.
        val expected = (entry.size - offset).coerceAtLeast(0)
        return object : FilterInputStream(raw) {
            private var received = 0L
            private var verified = false

            override fun read(): Int = if (verified) -1 else io { super.read().also { if (it < 0) atEnd() else received++ } }
            override fun read(b: ByteArray, off: Int, len: Int): Int = if (verified) -1 else io {
                super.read(b, off, len).also { if (it < 0) atEnd() else received += it }
            }

            private fun atEnd() {
                if (verified) return
                verified = true
                if (received < expected) throw FsException.ConnectionLost(IOException("transfer ended after $received of $expected bytes"))
                // Close the data connection before waiting for 226: over TLS vsftpd sends it only
                // after the client has shut the data channel down.
                super.close()
                if (!conn.client.completePendingCommand()) fail(conn, path)
            }

            override fun close() {
                // Closing the data connection early makes the server answer 426; that is expected.
                runCatching { super.close() }
                if (!verified) runCatching { conn.client.completePendingCommand() }
                conn.close()
            }
        }
    }

    override suspend fun openWrite(path: String, mode: WriteMode): OutputStream {
        val existing = cmd { c -> findEntry(c, path) }
        if (existing?.isDirectory == true) throw FsException.IsADirectory(path)
        if (mode == WriteMode.CREATE_NEW && existing != null) throw FsException.AlreadyExists(path)
        val (conn, raw) = transfer(path) { c ->
            if (mode == WriteMode.APPEND) c.client.appendFileStream(path) else c.client.storeFileStream(path)
        }
        return object : FilterOutputStream(raw) {
            override fun write(b: Int) = io { out.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) = io { out.write(b, off, len) }
            override fun close() {
                try {
                    io { out.close() }
                    val ok = io { conn.client.completePendingCommand() }
                    if (!ok) fail(conn, path)
                } finally {
                    conn.close()
                }
            }
        }
    }

    private inline fun <T> io(block: () -> T): T = try {
        block()
    } catch (e: FsException) {
        throw e
    } catch (e: IOException) {
        throw mapError(e)
    }

    override suspend fun createDirectory(path: String) = cmd(retry = false) { c ->
        if (findEntry(c, path) != null) throw FsException.AlreadyExists(path)
        val parent = path.substringBeforeLast('/').ifEmpty { "/" }
        if (findEntry(c, parent) == null) throw FsException.NotFound(parent)
        if (!c.client.makeDirectory(path)) fail(c, path)
    }

    override suspend fun delete(path: String) = cmd(retry = false) { c ->
        val f = findEntry(c, path) ?: throw FsException.NotFound(path)
        if (f.isDirectory) {
            if (!c.client.removeDirectory(path)) {
                if (!listRaw(c, path).isNullOrEmpty()) throw FsException.DirectoryNotEmpty(path)
                fail(c, path)
            }
        } else if (!c.client.deleteFile(path)) {
            fail(c, path)
        }
    }

    override suspend fun rename(from: String, to: String, replace: Boolean) = cmd(retry = false) { c ->
        findEntry(c, from) ?: throw FsException.NotFound(from)
        val caseOnly = from.equals(to, ignoreCase = true) && from != to
        val target = if (caseOnly) null else findEntry(c, to)
        if (target != null) {
            if (!replace) throw FsException.AlreadyExists(to)
            if (target.isDirectory) throw FsException.IsADirectory(to)
            // FTP has no atomic replace: move the target aside first so that it can be restored.
            val aside = to.substringBeforeLast('/') + "/.files-replace-" + System.nanoTime()
            if (!c.client.rename(to, aside)) fail(c, to)
            if (!c.client.rename(from, to)) {
                c.client.rename(aside, to)
                fail(c, from)
            }
            c.client.deleteFile(aside)
            return@cmd
        }
        if (!c.client.rename(from, to)) fail(c, from)
    }

    override suspend fun setLastModified(path: String, millis: Long) = cmd(retry = false) { c ->
        if (!c.has("MFMT")) return@cmd
        val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        c.client.setModificationTime(path, fmt.format(millis))
        Unit
    }

    override fun close() = holder.close()
}
