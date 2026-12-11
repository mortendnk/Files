/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.remote

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * A TCP proxy in front of a test server that can cut every connection once the client has sent a
 * given number of bytes, like a server that dies in the middle of an upload. Works for TLS too,
 * since it only forwards bytes.
 */
class CuttingProxy(private val targetPort: Int) : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val sockets = java.util.Collections.synchronizedList(mutableListOf<Socket>())
    private val budget = AtomicLong(Long.MAX_VALUE)

    val port: Int get() = server.localPort

    init {
        thread(isDaemon = true, name = "cutting-proxy") {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                val upstream = Socket(InetAddress.getLoopbackAddress(), targetPort)
                sockets += client; sockets += upstream
                pump(client, upstream, counted = true)
                pump(upstream, client, counted = false)
            }
        }
    }

    /** From now on, cut all connections once the client has sent [bytes] more bytes. */
    fun cutAfter(bytes: Long) = budget.set(bytes)

    private fun pump(from: Socket, to: Socket, counted: Boolean) = thread(isDaemon = true) {
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = from.getInputStream().read(buf)
                if (n < 0) break
                if (counted && budget.addAndGet(-n.toLong()) < 0) {
                    cutAll()
                    break
                }
                to.getOutputStream().write(buf, 0, n)
            }
        } catch (_: Exception) {
        } finally {
            runCatching { to.shutdownOutput() }
        }
    }

    private fun cutAll() = synchronized(sockets) { sockets.forEach { runCatching { it.close() } } }

    override fun close() {
        server.close()
        cutAll()
    }
}
