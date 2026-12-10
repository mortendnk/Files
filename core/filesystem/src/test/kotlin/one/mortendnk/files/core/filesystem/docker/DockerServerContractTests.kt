/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.docker

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.ftp.FtpFileSystem
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import one.mortendnk.files.core.filesystem.sftp.SftpFileSystem
import one.mortendnk.files.core.filesystem.smb.SmbFileSystem
import one.mortendnk.files.core.filesystem.webdav.WebDavFileSystem
import one.mortendnk.files.core.testing.FileSystemContractTest
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The provider contract against real servers from tools/test-env (Samba, OpenSSH, vsftpd, rclone,
 * Apache mod_dav). Skipped unless FILES_TEST_SERVERS=1; CI starts the servers and sets it.
 *
 * Trust on first use is exercised like a user would: the first connection must fail with the
 * fingerprint, which the test then "accepts".
 */
abstract class DockerContractTest : FileSystemContractTest() {
    override val supportsLargeFiles = System.getenv("FILES_TEST_LARGE") == "1"

    protected val host = System.getenv("FILES_TEST_HOST") ?: "127.0.0.1"

    protected fun password(user: String = "testuser", pass: String = "testpass") = Credentials.Password(user, pass.toCharArray())

    protected abstract fun newFs(trust: TrustSnapshot): FileSystem

    /** Connects once without trust and returns what a user accepting the prompt would store. */
    protected open fun firstUseTrust(): TrustSnapshot = TrustSnapshot()

    override fun createFileSystem(): FileSystem {
        assumeTrue("Docker test servers not running (set FILES_TEST_SERVERS=1)", System.getenv("FILES_TEST_SERVERS") == "1")
        return newFs(firstUseTrust())
    }

    protected open val testRoot = ""

    override fun createTestDirectory(fs: FileSystem): String {
        val name = "$testRoot/t" + System.nanoTime()
        runBlocking { fs.createDirectory(name) }
        return name
    }

    protected fun certificateTrust(probe: FileSystem): TrustSnapshot = try {
        runBlocking { probe.list("/") }
        TrustSnapshot()
    } catch (e: FsException.CertificateUntrusted) {
        TrustSnapshot(certificateSha256 = e.sha256Fingerprint)
    } finally {
        probe.close()
    }
}

class SambaContractTest : DockerContractTest() {
    // Samba on Linux stores names as given, but SMB clients treat names case-insensitively.
    override val testRoot = "/private"

    // The SMB protocol forbids \ / : * ? " < > | in names; the provider rejects them up front.
    override val allowsWindowsReservedCharacters = false

    private fun config(credentials: Credentials = password()) =
        RemoteConfig(Protocol.SMB, host, 1445, credentials)

    override fun newFs(trust: TrustSnapshot) = SmbFileSystem(FileSystemId.Remote(10), config())

    @Test
    fun shareListShowsDiskSharesOnly() = test {
        val names = fs.list("/").map { it.name }
        assertThat(names).containsAtLeast("private", "public", "Ümläut Freigabe")
        assertThat(names.none { it.endsWith("$") }).isTrue()
    }

    @Test
    fun guestCanUsePublicShare() = test {
        val guest = SmbFileSystem(FileSystemId.Remote(11), config(Credentials.Guest))
        try {
            val dir = "/public/g" + System.nanoTime()
            guest.createDirectory(dir)
            guest.delete(dir)
        } finally {
            guest.close()
        }
    }

    @Test
    fun wrongPasswordFailsAuthentication() = test {
        val other = SmbFileSystem(FileSystemId.Remote(12), config(password(pass = "wrong")))
        try {
            assertThrows<FsException.AuthenticationFailed> { runBlocking { other.list("/") } }
        } finally {
            other.close()
        }
    }
}

class OpenSshContractTest : DockerContractTest() {
    override val testRoot = "/config"

    private fun config() = RemoteConfig(Protocol.SFTP, host, 2222, password())

    override fun newFs(trust: TrustSnapshot) = SftpFileSystem(FileSystemId.Remote(20), config(), trust)

    override fun firstUseTrust(): TrustSnapshot {
        val probe = SftpFileSystem(FileSystemId.Remote(21), config(), TrustSnapshot())
        return try {
            runBlocking { probe.list("/") }
            throw AssertionError("connected without accepting the host key")
        } catch (e: FsException.HostKeyUnknown) {
            TrustSnapshot(hostKeys = mapOf(e.keyType to e.fingerprint))
        } finally {
            probe.close()
        }
    }

    @Test
    fun privateKeyAuthentication() = test {
        val keyFile = java.io.File(System.getenv("FILES_TEST_ENV_DIR") ?: "../../tools/test-env", "keys/id_ed25519")
        assumeTrue("test key not generated", keyFile.exists())
        val keyFs = SftpFileSystem(
            FileSystemId.Remote(22),
            RemoteConfig(Protocol.SFTP, host, 2222, Credentials.PrivateKey("testuser", keyFile.readText(), null)),
            firstUseTrust(),
        )
        try {
            assertThat(keyFs.list(testRoot).map { it.name }).isNotEmpty()
        } finally {
            keyFs.close()
        }
    }
}

open class VsftpdContractTest : DockerContractTest() {
    protected open val protocol = Protocol.FTP
    protected open val port = 2121

    protected fun config() = RemoteConfig(protocol, host, port, password())

    override fun newFs(trust: TrustSnapshot): FileSystem = FtpFileSystem(FileSystemId.Remote(30), config(), trust)

    override fun firstUseTrust(): TrustSnapshot =
        if (protocol == Protocol.FTP) TrustSnapshot() else certificateTrust(FtpFileSystem(FileSystemId.Remote(31), config(), TrustSnapshot()))
}

class VsftpdExplicitTlsContractTest : VsftpdContractTest() {
    override val protocol = Protocol.FTPS_EXPLICIT
}

class VsftpdImplicitTlsContractTest : VsftpdContractTest() {
    override val protocol = Protocol.FTPS_IMPLICIT
    override val port = 2990
}

abstract class WebDavServerContractTest : DockerContractTest() {
    protected abstract val protocol: Protocol
    protected abstract val port: Int
    protected open val options: Map<String, String> = emptyMap()

    protected fun config() = RemoteConfig(protocol, host, port, password(), options)

    override fun newFs(trust: TrustSnapshot): FileSystem = WebDavFileSystem(FileSystemId.Remote(40), config(), trust)

    override fun firstUseTrust(): TrustSnapshot =
        if (protocol == Protocol.WEBDAV) TrustSnapshot() else certificateTrust(WebDavFileSystem(FileSystemId.Remote(41), config(), TrustSnapshot()))
}

class RcloneWebDavContractTest : WebDavServerContractTest() {
    override val protocol = Protocol.WEBDAV
    override val port = 8080
    override val options = mapOf("allow_basic_http" to "true")
}

class RcloneWebDavTlsContractTest : WebDavServerContractTest() {
    override val protocol = Protocol.WEBDAVS
    override val port = 8443
}

class ApacheWebDavBasicContractTest : WebDavServerContractTest() {
    override val protocol = Protocol.WEBDAVS
    override val port = 8444
    override val options = mapOf("path" to "/basic")
}

class ApacheWebDavDigestContractTest : WebDavServerContractTest() {
    override val protocol = Protocol.WEBDAV
    override val port = 8081
    override val options = mapOf("path" to "/digest")
}
