/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.security.TrustStore
import java.io.Closeable
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class Protocol(val defaultPort: Int, val scheme: String) {
    SMB(445, "smb"),
    SFTP(22, "sftp"),
    FTP(21, "ftp"),
    FTPS_EXPLICIT(21, "ftpes"),
    FTPS_IMPLICIT(990, "ftps"),
    WEBDAV(80, "dav"),
    WEBDAVS(443, "davs"),
}

/**
 * Credentials for one connection. Secret material is held in [CharArray]/[ByteArray] so that it can
 * be wiped after use and never ends up in a `toString()` (which is overridden to hide it).
 */
sealed interface Credentials {
    data object Anonymous : Credentials

    /** SMB guest login (no password). */
    data object Guest : Credentials

    class Password(val username: String, val password: CharArray, val domain: String? = null) : Credentials {
        override fun toString() = "Password(username=$username, password=***)"
    }

    class PrivateKey(val username: String, val keyPem: String, val passphrase: CharArray?) : Credentials {
        override fun toString() = "PrivateKey(username=$username, key=***)"
    }
}

/** Everything a provider needs to connect. Built by core:data from a stored connection. */
data class RemoteConfig(
    val protocol: Protocol,
    val host: String,
    val port: Int = protocol.defaultPort,
    val credentials: Credentials,
    /** Protocol specific, non-secret options (see each provider). */
    val options: Map<String, String> = emptyMap(),
    val connectTimeoutMillis: Int = 15_000,
    val readTimeoutMillis: Int = 30_000,
) {
    init {
        require(host.isNotBlank()) { "host" }
        // Host names never carry paths, credentials or whitespace; reject early instead of building URLs from them.
        require(host.none { it.isWhitespace() || it in "/\\@?#" }) { "Invalid host" }
        require(port in 1..65535) { "port" }
    }
}

/**
 * Maps generic network failures onto [FsException]. Provider specific exceptions are mapped by the
 * provider before falling back to this.
 */
fun mapNetworkError(host: String, e: Throwable): FsException = when (e) {
    is FsException -> e
    is UnknownHostException, is NoRouteToHostException, is ConnectException -> FsException.HostUnreachable(host, e)
    is SocketTimeoutException -> FsException.Timeout(e)
    is SSLException -> FsException.Generic("TLS: ${e.message}", e)
    is InterruptedIOException -> FsException.Timeout(e)
    is IOException -> FsException.ConnectionLost(e)
    else -> FsException.Generic(e.message ?: e.javaClass.simpleName, e)
}

/**
 * Holds one lazily opened connection of type [C]. Operations go through [use], which connects on
 * first use, and reconnects once if the connection turned out to be dead (servers drop idle
 * sessions). Only operations that are safe to repeat pass `retry = true`.
 */
class ConnectionHolder<C : Closeable>(
    private val host: String,
    private val connect: () -> C,
    private val isAlive: (C) -> Boolean,
    private val mapError: (Throwable) -> FsException,
) : Closeable {
    private val mutex = Mutex()

    @Volatile
    private var current: C? = null

    private suspend fun get(): C = mutex.withLock {
        current?.takeIf(isAlive) ?: run {
            current?.let { runCatching { it.close() } }
            current = null
            withContext(Dispatchers.IO) { connect() }.also { current = it }
        }
    }

    private suspend fun discard(c: C) = mutex.withLock {
        if (current === c) {
            runCatching { c.close() }
            current = null
        }
    }

    suspend fun <T> use(retry: Boolean = true, block: (C) -> T): T {
        val first = try {
            get()
        } catch (e: Throwable) {
            throw mapError(e)
        }
        return try {
            withContext(Dispatchers.IO) { block(first) }
        } catch (e: Throwable) {
            val mapped = mapError(e)
            if (mapped !is FsException.ConnectionLost) throw mapped
            discard(first)
            if (!retry) throw mapped
            val second = try { get() } catch (e2: Throwable) { throw mapError(e2) }
            try {
                withContext(Dispatchers.IO) { block(second) }
            } catch (e2: Throwable) {
                throw mapError(e2)
            }
        }
    }

    /** Hands out the connection for streams that outlive a single call. */
    suspend fun acquire(): C = try { get() } catch (e: Throwable) { throw mapError(e) }

    override fun close() {
        current?.let { runCatching { it.close() } }
        current = null
    }

    @Suppress("unused")
    val hostName: String get() = host
}

/** Read-only view of the user's trust decisions, loaded before connecting. */
class TrustSnapshot(
    val hostKeys: Map<String, String> = emptyMap(),
    val certificateSha256: String? = null,
) {
    companion object {
        suspend fun load(store: TrustStore?, host: String, port: Int): TrustSnapshot = if (store == null) {
            TrustSnapshot()
        } else {
            TrustSnapshot(store.hostKeyFingerprints(host, port), store.certificateFingerprint(host, port))
        }
    }
}

/** Joins a server side base directory with a file system path. */
internal fun joinRemote(base: String, path: String): String {
    val b = base.trimEnd('/')
    return if (path == "/") b.ifEmpty { "/" } else b + path
}
