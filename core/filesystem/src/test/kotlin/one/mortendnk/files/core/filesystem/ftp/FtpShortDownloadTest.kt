/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.ftp

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.ftplet.Authority
import org.apache.ftpserver.ftplet.DefaultFtplet
import org.apache.ftpserver.ftplet.FtpRequest
import org.apache.ftpserver.ftplet.FtpSession
import org.apache.ftpserver.ftplet.FtpletResult
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.junit.AfterClass
import org.junit.Assert.assertThrows
import org.junit.BeforeClass
import org.junit.Test
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path

/**
 * FTP ends a download by closing the data connection, which a server that dies does too. A download
 * that ends before the announced size must fail, never produce a silently truncated file. The
 * server here cuts the file in half right before sending it.
 */
class FtpShortDownloadTest {
    companion object {
        private lateinit var root: Path
        private lateinit var server: FtpServer
        private var port = 0

        @JvmStatic @BeforeClass
        fun start() {
            root = Files.createTempDirectory("ftp-short")
            val factory = FtpServerFactory()
            factory.userManager.save(BaseUser().apply {
                name = "testuser"
                password = "testpass"
                homeDirectory = root.toString()
                authorities = listOf<Authority>(WritePermission())
            })
            factory.ftplets = linkedMapOf("shrink" to object : DefaultFtplet() {
                override fun beforeCommand(session: FtpSession, request: FtpRequest): FtpletResult {
                    if (request.command == "RETR" && request.argument.endsWith("shrinks.bin")) {
                        RandomAccessFile(root.resolve("shrinks.bin").toFile(), "rw").use { it.setLength(it.length() / 2) }
                    }
                    return FtpletResult.DEFAULT
                }
            })
            val listener = ListenerFactory().apply { port = 0; serverAddress = "127.0.0.1" }.createListener()
            factory.addListener("default", listener)
            server = factory.createServer().also { it.start() }
            port = listener.port
        }
        @JvmStatic @AfterClass
        fun stop() {
            server.stop()
            root.toFile().deleteRecursively()
        }
    }

    private fun fs() = FtpFileSystem(
        FileSystemId.Remote(1),
        RemoteConfig(Protocol.FTP, "127.0.0.1", port, Credentials.Password("testuser", "testpass".toCharArray())),
        TrustSnapshot(),
    )

    @Test
    fun downloadEndingBeforeTheAnnouncedSizeFails() {
        Files.write(root.resolve("shrinks.bin"), ByteArray(4 * 1024 * 1024) { it.toByte() })
        fs().use { fs ->
            val e = assertThrows(FsException::class.java) {
                runBlocking { fs.openRead("/shrinks.bin", 0) }.use { it.readBytes() }
            }
            assertThat(e).isInstanceOf(FsException.ConnectionLost::class.java)
            assertThat(e.cause?.message).contains("transfer ended after")
        }
    }

    @Test
    fun completeDownloadIsConfirmed() {
        val data = ByteArray(3 * 1024 * 1024 + 17) { (it * 7).toByte() }
        Files.write(root.resolve("whole.bin"), data)
        fs().use { fs ->
            assertThat(runBlocking { fs.openRead("/whole.bin", 0) }.use { it.readBytes() }).isEqualTo(data)
            assertThat(runBlocking { fs.openRead("/whole.bin", 1000) }.use { it.readBytes() }).isEqualTo(data.copyOfRange(1000, data.size))
        }
    }
}
