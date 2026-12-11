/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.webdav

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.WriteMode
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.CuttingProxy
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.TestCertificates
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import one.mortendnk.files.core.security.Fingerprints
import one.mortendnk.files.core.testing.FileSystemContractTest
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

open class WebDavContractTest : FileSystemContractTest() {

    override val supportsLargeFiles = false

    protected lateinit var dav: FakeDavServer

    protected open fun newServer() = FakeDavServer(FakeDavServer.Auth.DIGEST).also { it.start() }

    protected open fun config(password: String = "testpass", options: Map<String, String> = emptyMap()) = RemoteConfig(
        protocol = Protocol.WEBDAV,
        host = "127.0.0.1",
        port = dav.server.port,
        credentials = Credentials.Password("testuser", password.toCharArray()),
        options = mapOf("path" to dav.basePath) + options,
    )

    protected open fun trust() = TrustSnapshot()

    override fun createFileSystem(): FileSystem {
        dav = newServer()
        return WebDavFileSystem(FileSystemId.Remote(1), config(), trust())
    }

    override fun createTestDirectory(fs: FileSystem): String {
        runBlocking { fs.createDirectory("/test") }
        return "/test"
    }

    override fun cleanUp(fs: FileSystem, dir: String) {
        super.cleanUp(fs, dir)
        dav.shutdown()
    }

    @Test
    fun wrongPasswordFailsAuthentication() = test {
        val other = WebDavFileSystem(FileSystemId.Remote(2), config("wrong"), trust())
        assertThrows<FsException.AuthenticationFailed> { runBlocking { other.list("/") } }
    }

    /** Regression: a writer blocked on the full upload pipe waited forever once the request had died. */
    @Test
    fun uploadFailsWhenTheConnectionDropsMidBody() = test {
        CuttingProxy(dav.server.port).use { proxy ->
            val through = WebDavFileSystem(FileSystemId.Remote(3), config().copy(port = proxy.port), trust())
            proxy.cutAfter(1024 * 1024)
            val upload = Executors.newSingleThreadExecutor()
            try {
                val outcome = upload.submit<Throwable?> {
                    runCatching {
                        runBlocking { through.openWrite(dir.child("dropped.bin").path, WriteMode.CREATE_NEW) }.use { out ->
                            val chunk = ByteArray(64 * 1024)
                            repeat(256) { out.write(chunk) } // 16 MiB, far more than the pipe holds
                        }
                    }.exceptionOrNull()
                }.get(60, TimeUnit.SECONDS) // a hang fails here with TimeoutException
                assertThat(outcome).isInstanceOf(FsException::class.java)
            } finally {
                upload.shutdownNow()
                through.close()
            }
        }
        assertThat(fs.list(dir.path).map { it.name }).doesNotContain("dropped.bin")
    }

    @Test
    fun readBeyondEndReturnsNothing() = test {
        val f = dir.child("small.bin")
        write(f, byteArrayOf(1, 2, 3))
        assertThat(read(f, offset = 3)).isEmpty()
    }
}

/** Apache-style server that redirects collections without trailing slash. */
class WebDavSlashRedirectTest : WebDavContractTest() {
    override fun newServer() = FakeDavServer(FakeDavServer.Auth.DIGEST, slashRedirect = true).also { it.start() }
}

class WebDavBasicAuthTest : WebDavContractTest() {
    override fun newServer() = FakeDavServer(FakeDavServer.Auth.BASIC).also { it.start() }
    override fun config(password: String, options: Map<String, String>) =
        super.config(password, mapOf("allow_basic_http" to "true") + options)

    @Test
    fun basicOverPlainHttpIsRefusedWithoutConsent() = test {
        val other = WebDavFileSystem(
            FileSystemId.Remote(3),
            super.config("testpass", mapOf("allow_basic_http" to "false")),
            trust(),
        )
        assertThrows<FsException.AuthenticationFailed> { runBlocking { other.list("/") } }
    }
}

class WebDavHttpsTest : WebDavContractTest() {
    private val cert = TestCertificates.selfSigned()
    private val pinned get() = Fingerprints.certificateSha256(cert.certificate)

    override fun newServer() = FakeDavServer(FakeDavServer.Auth.DIGEST).also {
        it.server.useHttps(cert.serverSslContext().socketFactory)
        it.start()
    }

    override fun config(password: String, options: Map<String, String>) = super.config(password, options).copy(protocol = Protocol.WEBDAVS)

    override fun trust() = TrustSnapshot(certificateSha256 = pinned)

    @Test
    fun untrustedCertificateIsReported() = test {
        val other = WebDavFileSystem(FileSystemId.Remote(4), config(), TrustSnapshot())
        try {
            other.list("/")
            throw AssertionError("accepted an untrusted certificate")
        } catch (e: FsException.CertificateUntrusted) {
            assertThat(e.sha256Fingerprint).isEqualTo(pinned)
        }
    }
}
