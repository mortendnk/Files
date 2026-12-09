/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.sftp

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import one.mortendnk.files.core.security.Fingerprints
import one.mortendnk.files.core.testing.FileSystemContractTest
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * Runs the provider contract against an embedded Apache MINA SSHD server, plus the security
 * behaviour that is specific to SFTP (host key TOFU, authentication errors). The Docker based
 * OpenSSH server in tools/test-env covers the same contract against a real-world server in CI.
 */
class SftpContractTest : FileSystemContractTest() {

    override val supportsLargeFiles = false

    // The embedded server stores files in the local temp directory, which is NTFS on Windows.
    override val allowsWindowsReservedCharacters = !System.getProperty("os.name").startsWith("Windows")

    companion object {
        private lateinit var server: SshServer
        private lateinit var root: Path
        private lateinit var keyType: String
        private lateinit var fingerprint: String

        @JvmStatic
        @BeforeClass
        fun startServer() {
            root = Files.createTempDirectory("sftp-contract")
            server = SshServer.setUpDefaultServer().apply {
                host = "127.0.0.1"
                port = 0
                keyPairProvider = SimpleGeneratorHostKeyProvider(Files.createTempFile("hostkey", ".ser").also { Files.delete(it) })
                setPasswordAuthenticator { user, pass, _ -> user == "testuser" && pass == "testpass" }
                subsystemFactories = listOf(SftpSubsystemFactory())
                fileSystemFactory = VirtualFileSystemFactory(root)
                start()
            }
            val key = server.keyPairProvider.loadKeys(null).first().public
            keyType = KeyType.fromKey(key).toString()
            fingerprint = Fingerprints.sshSha256(Buffer.PlainBuffer().putPublicKey(key).compactData)
        }

        @JvmStatic
        @AfterClass
        fun stopServer() {
            server.stop(true)
            root.toFile().deleteRecursively()
        }

        @Suppress("unused")
        private val keepImport = KeyPairProvider.EMPTY_KEYPAIR_PROVIDER
    }

    private fun config(password: String = "testpass") = RemoteConfig(
        protocol = Protocol.SFTP,
        host = "127.0.0.1",
        port = server.port,
        credentials = Credentials.Password("testuser", password.toCharArray()),
    )

    private fun newFs(trust: TrustSnapshot = TrustSnapshot(hostKeys = mapOf(keyType to fingerprint)), password: String = "testpass") =
        SftpFileSystem(FileSystemId.Remote(1), config(password), trust)

    override fun createFileSystem(): FileSystem = newFs()

    override fun createTestDirectory(fs: FileSystem): String {
        val name = "/t" + System.nanoTime()
        runBlocking { fs.createDirectory(name) }
        return name
    }

    @Test
    fun unknownHostKeyIsReportedWithFingerprint() = test {
        val other = newFs(TrustSnapshot())
        try {
            other.list("/")
            throw AssertionError("connected without a trusted host key")
        } catch (e: FsException.HostKeyUnknown) {
            assertThat(e.fingerprint).isEqualTo(fingerprint)
            assertThat(e.keyType).isEqualTo(keyType)
        } finally {
            other.close()
        }
    }

    @Test
    fun changedHostKeyIsRefused() = test {
        val other = newFs(TrustSnapshot(hostKeys = mapOf(keyType to "SHA256:somethingelse")))
        try {
            other.list("/")
            throw AssertionError("connected although the host key changed")
        } catch (e: FsException.HostKeyChanged) {
            assertThat(e.storedFingerprint).isEqualTo("SHA256:somethingelse")
        } finally {
            other.close()
        }
    }

    @Test
    fun wrongPasswordFailsAuthentication() = test {
        val other = newFs(password = "wrong")
        try {
            assertThrows<FsException.AuthenticationFailed> { runBlocking { other.list("/") } }
        } finally {
            other.close()
        }
    }

    @Test
    fun unreachableHostIsReported() = test {
        val closedPort = java.net.ServerSocket(0).use { it.localPort }
        val other = SftpFileSystem(
            FileSystemId.Remote(2),
            config().copy(port = closedPort, connectTimeoutMillis = 2000),
            TrustSnapshot(),
        )
        try {
            assertThrows<FsException.HostUnreachable> { runBlocking { other.list("/") } }
        } finally {
            other.close()
        }
    }

    @Test
    fun reconnectsAfterServerDroppedSession() = test {
        fs.list(dir.path)
        server.activeSessions.forEach { it.close(true) }
        // The next idempotent call reconnects transparently.
        assertThat(fs.list(dir.path)).isEmpty()
    }
}
