/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.docker

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import one.mortendnk.files.core.filesystem.ConflictChoice
import one.mortendnk.files.core.filesystem.ConflictDecision
import one.mortendnk.files.core.filesystem.ConflictResolver
import one.mortendnk.files.core.filesystem.FileOperations
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.WriteMode
import one.mortendnk.files.core.filesystem.ftp.FtpFileSystem
import one.mortendnk.files.core.filesystem.local.LocalFileSystem
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import one.mortendnk.files.core.filesystem.sftp.SftpFileSystem
import one.mortendnk.files.core.filesystem.smb.SmbFileSystem
import one.mortendnk.files.core.filesystem.webdav.WebDavFileSystem
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestName
import org.junit.rules.Timeout
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Kills the Docker server in the middle of a transfer, in both directions: the copy must end with
 * a clear error (no hang, no crash), the target must not contain the file under its final name,
 * and a fresh connection must work once the server is back.
 *
 * Stops containers, so it runs on its own after the contract tests: FILES_TEST_DISRUPT=1 (CI job
 * `contract`, last step). The transfer is paused inside the progress callback while the container
 * is killed, so the timing is deterministic.
 */
abstract class ServerGoneDuringTransferTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** A hang is the failure this test exists to find: report it with the stuck thread's stack. */
    @get:Rule
    val timeout: Timeout = Timeout.builder().withTimeout(5, TimeUnit.MINUTES).withLookingForStuckThread(true).build()

    @get:Rule
    val name = TestName()

    private fun log(msg: String) = println("[${javaClass.simpleName}.${name.methodName}] $msg")

    private val host = System.getenv("FILES_TEST_HOST") ?: "127.0.0.1"
    private val envDir = File(System.getenv("FILES_TEST_ENV_DIR") ?: "../../tools/test-env")

    protected abstract val service: String
    protected abstract val port: Int
    protected abstract val root: String
    protected abstract fun connect(): FileSystem

    protected fun config(protocol: Protocol, port: Int, options: Map<String, String> = emptyMap()) =
        RemoteConfig(protocol, host, port, Credentials.Password("testuser", "testpass".toCharArray()), options)

    private val local = LocalFileSystem(id = FileSystemId.Local)
    private lateinit var remote: FileSystem
    private lateinit var dir: String

    @Before
    fun setUp() {
        assumeTrue("set FILES_TEST_DISRUPT=1 (stops Docker containers)", System.getenv("FILES_TEST_DISRUPT") == "1")
        log("connecting")
        remote = connect()
        dir = "$root/gone" + System.nanoTime()
        runBlocking { remote.createDirectory(dir) }
        log("connected, created $dir")
    }

    @After
    fun tearDown() {
        if (!::remote.isInitialized) return
        log("tearing down")
        remote.close()
        runCatching { val fs = connect(); runBlocking { fs.deleteRecursivelyQuietly(dir) }; fs.close() }
    }

    private suspend fun FileSystem.deleteRecursivelyQuietly(path: String) {
        for (e in runCatching { list(path) }.getOrDefault(emptyList())) {
            val child = "$path/${e.name}"
            if (e.isDirectory) deleteRecursivelyQuietly(child) else runCatching { delete(child) }
        }
        runCatching { delete(path) }
    }

    private fun compose(vararg args: String) {
        val p = ProcessBuilder(listOf("docker", "compose", "-f", File(envDir, "docker-compose.yml").path) + args)
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor(120, TimeUnit.SECONDS) && p.exitValue() == 0) { "docker compose ${args.joinToString(" ")} failed: $out" }
    }

    /** Starts the server again and waits until a fresh connection can list [dir]. */
    private fun restartAndReconnect(): FileSystem {
        log("starting $service again")
        compose("start", service)
        val deadline = System.currentTimeMillis() + 90_000
        while (true) {
            val ok = runCatching { Socket().use { it.connect(InetSocketAddress(host, port), 1000) } }.isSuccess
            if (ok) {
                // The port opens before the daemon is ready (sshd resets early connections).
                val fs = runCatching { connect() }.onFailure { log("not back yet: $it") }.getOrNull()
                if (fs != null) {
                    val listed = runCatching { runBlocking { fs.list(dir) } }
                    if (listed.isSuccess) { log("reconnected"); return fs }
                    log("not back yet: ${listed.exceptionOrNull()}")
                    fs.close()
                }
            }
            check(System.currentTimeMillis() < deadline) { "$service did not come back" }
            Thread.sleep(1000)
        }
    }

    private fun ops(): FileOperations = FileOperations { id -> if (id == FileSystemId.Local) local else remote }

    /** Copies [source] into [targetDir], killing the server once 2 MiB have gone through. */
    private fun copyAndKill(source: FsPath, targetDir: FsPath): List<FsException> = runBlocking {
        var killed = false
        val result = withTimeout(180_000) {
            ops().copy(listOf(source), targetDir, ConflictResolver { _, _ -> ConflictDecision(ConflictChoice.OVERWRITE) }) { p ->
                if (!killed && p.doneBytes >= 2L * 1024 * 1024) {
                    killed = true
                    log("killing $service at ${p.doneBytes} bytes")
                    compose("kill", service)
                    log("killed, transfer continues")
                }
            }
        }
        log("copy ended: ${result.failures.map { it.second }}")
        assertThat(killed).isTrue()
        result.failures.map { it.second }
    }

    @Test
    fun downloadFailsCleanlyWhenServerDies() {
        runBlocking { remote.openWrite("$dir/big.bin", WriteMode.CREATE_NEW).use { it.write(Random.nextBytes(SIZE)) } }
        val target = tmp.newFolder("download")

        val failures = copyAndKill(FsPath(remote.id, "$dir/big.bin"), FsPath(FileSystemId.Local, target.path))

        assertThat(failures).hasSize(1)
        // Nothing half-written locally, not even the temporary file.
        assertThat(target.list()!!.toList()).isEmpty()
        restartAndReconnect().close()
    }

    @Test
    fun uploadFailsCleanlyWhenServerDies() {
        val source = File(tmp.root, "big.bin").apply { writeBytes(Random.nextBytes(SIZE)) }

        val failures = copyAndKill(FsPath(FileSystemId.Local, source.path), FsPath(remote.id, dir))

        assertThat(failures).hasSize(1)
        val fresh = restartAndReconnect()
        try {
            // The final name never appears for a half-uploaded file. The server died before the
            // temporary file could be removed; it keeps its hidden ".files-partial-" name.
            val names = runBlocking { fresh.list(dir) }.map { it.name }
            assertThat(names).doesNotContain("big.bin")
            assertThat(names.all { it.startsWith(FileOperations.TEMP_PREFIX) }).isTrue()
        } finally {
            fresh.close()
        }
    }

    private companion object {
        const val SIZE = 24 * 1024 * 1024
    }
}

class SambaServerGoneTest : ServerGoneDuringTransferTest() {
    override val service = "samba"
    override val port = 1445
    override val root = "/private"
    override fun connect(): FileSystem = SmbFileSystem(FileSystemId.Remote(110), config(Protocol.SMB, port))
}

class OpenSshServerGoneTest : ServerGoneDuringTransferTest() {
    override val service = "sftp"
    override val port = 2222
    override val root = "/config"
    override fun connect(): FileSystem {
        val cfg = config(Protocol.SFTP, port)
        val trust = try {
            SftpFileSystem(FileSystemId.Remote(121), cfg, TrustSnapshot()).use { runBlocking { it.list("/") } }
            TrustSnapshot()
        } catch (e: FsException.HostKeyUnknown) {
            TrustSnapshot(hostKeys = mapOf(e.keyType to e.fingerprint))
        }
        return SftpFileSystem(FileSystemId.Remote(120), cfg, trust)
    }
}

class VsftpdServerGoneTest : ServerGoneDuringTransferTest() {
    override val service = "ftp"
    override val port = 2121
    override val root = ""
    override fun connect(): FileSystem = FtpFileSystem(FileSystemId.Remote(130), config(Protocol.FTP, port), TrustSnapshot())
}

class RcloneWebDavServerGoneTest : ServerGoneDuringTransferTest() {
    override val service = "webdav-rclone"
    override val port = 8080
    override val root = ""
    override fun connect(): FileSystem =
        WebDavFileSystem(FileSystemId.Remote(140), config(Protocol.WEBDAV, port, mapOf("allow_basic_http" to "true")), TrustSnapshot())
}
