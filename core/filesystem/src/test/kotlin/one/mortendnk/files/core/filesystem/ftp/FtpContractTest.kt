/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.ftp

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.TestCertificates
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import one.mortendnk.files.core.security.Fingerprints
import one.mortendnk.files.core.testing.FileSystemContractTest
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.ftplet.Authority
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.ssl.SslConfigurationFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/** Embedded Apache FtpServer with plain FTP and explicit FTPS on two listeners. */
internal object EmbeddedFtp {
    lateinit var server: FtpServer
    lateinit var root: Path
    var plainPort = 0
    var tlsPort = 0
    lateinit var certificate: TestCertificates.Generated
    private var users = 0

    fun start() {
        if (users++ > 0) return
        root = Files.createTempDirectory("ftp-contract")
        certificate = TestCertificates.selfSigned()
        val factory = FtpServerFactory()
        factory.userManager.save(BaseUser().apply {
            name = "testuser"
            password = "testpass"
            homeDirectory = root.toString()
            authorities = listOf<Authority>(WritePermission())
        })
        val plain = ListenerFactory().apply { port = 0; serverAddress = "127.0.0.1" }.createListener()
        val ssl = SslConfigurationFactory().apply {
            keystoreFile = certificate.writeKeyStore()
            keystorePassword = TestCertificates.STORE_PASSWORD
            keystoreType = "PKCS12"
        }.createSslConfiguration()
        val tls = ListenerFactory().apply { port = 0; serverAddress = "127.0.0.1"; sslConfiguration = ssl }.createListener()
        factory.addListener("default", plain)
        factory.addListener("tls", tls)
        server = factory.createServer().also { it.start() }
        plainPort = plain.port
        tlsPort = tls.port
    }

    fun stop() {
        if (--users > 0) return
        server.stop()
        root.toFile().deleteRecursively()
    }
}

open class FtpContractTest : FileSystemContractTest() {

    override val supportsLargeFiles = false
    override val allowsWindowsReservedCharacters = !System.getProperty("os.name").startsWith("Windows")

    companion object {
        @JvmStatic @BeforeClass fun startServer() = EmbeddedFtp.start()
        @JvmStatic @AfterClass fun stopServer() = EmbeddedFtp.stop()
    }

    protected open fun config(password: String = "testpass") = RemoteConfig(
        protocol = Protocol.FTP,
        host = "127.0.0.1",
        port = EmbeddedFtp.plainPort,
        credentials = Credentials.Password("testuser", password.toCharArray()),
    )

    protected open fun trust() = TrustSnapshot()

    override fun createFileSystem(): FileSystem = FtpFileSystem(FileSystemId.Remote(1), config(), trust())

    override fun createTestDirectory(fs: FileSystem): String {
        val name = "/t" + System.nanoTime()
        runBlocking { fs.createDirectory(name) }
        return name
    }

    @Test
    fun wrongPasswordFailsAuthentication() = test {
        val other = FtpFileSystem(FileSystemId.Remote(2), config("wrong"), trust())
        try {
            assertThrows<FsException.AuthenticationFailed> { runBlocking { other.list("/") } }
        } finally {
            other.close()
        }
    }
}

class FtpsExplicitContractTest : FtpContractTest() {

    private val pinned get() = Fingerprints.certificateSha256(EmbeddedFtp.certificate.certificate)

    override fun config(password: String) = super.config(password).copy(protocol = Protocol.FTPS_EXPLICIT, port = EmbeddedFtp.tlsPort)

    override fun trust() = TrustSnapshot(certificateSha256 = pinned)

    @Test
    fun untrustedCertificateIsReportedNotAccepted() = test {
        val other = FtpFileSystem(FileSystemId.Remote(3), config(), TrustSnapshot())
        try {
            other.list("/")
            throw AssertionError("connected with an untrusted certificate")
        } catch (e: FsException.CertificateUntrusted) {
            assertThat(e.sha256Fingerprint).isEqualTo(pinned)
            assertThat(e.previousFingerprint).isNull()
            assertThat(e.subject).contains("CN=localhost")
        } finally {
            other.close()
        }
    }

    @Test
    fun changedCertificateIsReportedWithPreviousFingerprint() = test {
        val other = FtpFileSystem(FileSystemId.Remote(4), config(), TrustSnapshot(certificateSha256 = "00:11"))
        try {
            other.list("/")
            throw AssertionError("connected although the certificate changed")
        } catch (e: FsException.CertificateUntrusted) {
            assertThat(e.previousFingerprint).isEqualTo("00:11")
        } finally {
            other.close()
        }
    }
}
