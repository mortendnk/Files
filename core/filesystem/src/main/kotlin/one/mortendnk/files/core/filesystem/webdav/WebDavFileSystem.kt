/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Replaces the "webdav" provider of Material Files (Copyright (c) 2024 Hai Zhang), which was built
 * on a pinned dav4jvm commit. This implementation talks WebDAV directly through OkHttp; see
 * docs/audit/webdav.md and docs/DECISIONS.md for the reasoning.
 */

package one.mortendnk.files.core.filesystem.webdav

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.Pipe
import okio.buffer
import one.mortendnk.files.core.filesystem.Capabilities
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.WriteMode
import one.mortendnk.files.core.filesystem.remote.Credentials
import one.mortendnk.files.core.filesystem.remote.Protocol
import one.mortendnk.files.core.filesystem.remote.RemoteConfig
import one.mortendnk.files.core.filesystem.remote.TofuTrustManager
import one.mortendnk.files.core.filesystem.remote.TrustSnapshot
import one.mortendnk.files.core.filesystem.remote.mapNetworkError
import org.w3c.dom.Element
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.cert.X509Certificate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * WebDAV (RFC 4918) over HTTP or HTTPS.
 *
 * Options: `path` (server base path, e.g. "/remote.php/dav/files/name"), `allow_basic_http`
 * ("true" only after the user confirmed that Basic auth over plain HTTP exposes the password).
 */
class WebDavFileSystem(
    override val id: FileSystemId,
    private val config: RemoteConfig,
    private val trust: TrustSnapshot,
    baseClient: OkHttpClient? = null,
) : FileSystem {

    override val capabilities = Capabilities(
        append = false,
        setLastModified = false,
        nativeCopy = true,
        atomicReplace = true,
    )

    private val https = config.protocol == Protocol.WEBDAVS
    private val tm = if (https) TofuTrustManager(config.host, trust.certificateSha256) else null

    private val base: HttpUrl = HttpUrl.Builder()
        .scheme(if (https) "https" else "http")
        .host(config.host)
        .port(config.port)
        .apply {
            config.options["path"]?.split('/')?.filter { it.isNotEmpty() }?.forEach { addPathSegment(it) }
        }
        .build()

    private val client: OkHttpClient = (baseClient ?: OkHttpClient()).newBuilder()
        .connectTimeout(config.connectTimeoutMillis.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMillis.toLong(), TimeUnit.MILLISECONDS)
        .writeTimeout(config.readTimeoutMillis.toLong(), TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(true)
        .apply {
            val c = config.credentials
            if (c is Credentials.Password) {
                val auth = HttpAuthenticator(c.username, c.password, config.options["allow_basic_http"] == "true")
                authenticator(auth)
                addInterceptor(auth)
            }
            if (tm != null) {
                val defaultVerifier = OkHttpClient().hostnameVerifier
                sslSocketFactory(tm.sslContext().socketFactory, tm)
                hostnameVerifier { host, session ->
                    val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
                    tm.isPinned(leaf) || defaultVerifier.verify(host, session)
                }
            }
        }
        .build()

    private fun url(path: String): HttpUrl = base.newBuilder().apply {
        path.split('/').filter { it.isNotEmpty() }.forEach { addPathSegment(it) }
    }.build()

    /** Collections are addressed with a trailing slash; some servers redirect otherwise. */
    private fun dirUrl(path: String): HttpUrl = url(path).let { u ->
        if (u.encodedPath.endsWith("/")) u else u.newBuilder().addPathSegment("").build()
    }

    // --- HTTP helpers ------------------------------------------------------------------------

    /**
     * Apache (mod_dir) answers requests for a collection without trailing slash with a redirect to
     * the same URL plus "/". Only that exact redirect is followed; any other one is reported as is.
     */
    private suspend fun execute(request: Request): Response {
        val response = executeOnce(request)
        if (response.code !in setOf(301, 302, 307, 308)) return response
        val target = response.header("Location")?.let { request.url.resolve(it) }
        val slashed = request.url.newBuilder().addPathSegment("").build()
        if (target == null || target != slashed) return response
        response.close()
        return executeOnce(request.newBuilder().url(slashed).build())
    }

    private suspend fun executeOnce(request: Request): Response = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(mapError(e))
            override fun onResponse(call: Call, response: Response) = cont.resume(response)
        })
    }

    private fun mapError(e: Throwable): FsException = when {
        e is FsException -> e
        e is SSLPeerUnverifiedException -> tm?.problem ?: FsException.Generic("TLS: ${e.message}", e)
        e is SSLException -> tm?.problem ?: FsException.Generic("TLS: ${e.message}", e)
        else -> mapNetworkError(config.host, e)
    }

    private fun statusError(code: Int, path: String): FsException = when (code) {
        401 -> FsException.AuthenticationFailed()
        403, 423 -> FsException.AccessDenied(path)
        404, 409 -> FsException.NotFound(path)
        405 -> FsException.AlreadyExists(path)
        412 -> FsException.AlreadyExists(path)
        414 -> FsException.InvalidName(path.substringAfterLast('/'))
        507 -> FsException.NoSpace()
        else -> FsException.Generic("HTTP $code for $path")
    }

    private inline fun <T> Response.check(path: String, vararg ok: Int, block: (Response) -> T): T = use {
        if (code !in ok && !(ok.isEmpty() && isSuccessful)) throw statusError(code, path)
        block(this)
    }

    // --- PROPFIND ----------------------------------------------------------------------------

    private suspend fun propfind(path: String, depth: Int): List<FileEntry> {
        val body = PROPFIND_BODY.toRequestBody(XML)
        val request = Request.Builder().url(url(path)).method("PROPFIND", body).header("Depth", depth.toString()).build()
        val response = execute(request)
        val xml = response.check(path, 207) { withContext(Dispatchers.IO) { it.body.bytes() } }
        return withContext(Dispatchers.IO) { parseMultistatus(path, xml) }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun parseMultistatus(requestPath: String, xml: ByteArray): List<FileEntry> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // Android's parser throws UnsupportedOperationException for these setters (it never
            // expands external entities or XInclude anyway); on the JVM they harden the parser.
            runCatching { isExpandEntityReferences = false }
            runCatching { isXIncludeAware = false }
            // No DTDs, no external entities (XXE): a malicious server must not read local files.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        }
        val doc = try {
            factory.newDocumentBuilder().parse(xml.inputStream())
        } catch (e: Exception) {
            throw FsException.Corrupt("Invalid WebDAV response", e)
        }
        val basePath = base.encodedPath.trimEnd('/')
        val out = ArrayList<FileEntry>()
        val responses = doc.getElementsByTagNameNS(DAV, "response")
        for (i in 0 until responses.length) {
            val r = responses.item(i) as Element
            val href = r.child("href")?.textContent?.trim() ?: continue
            val encodedPath = runCatching { URI(href).rawPath ?: href }.getOrDefault(href)
            if (!encodedPath.startsWith(basePath)) continue
            val segments = encodedPath.removePrefix(basePath).split('/').filter { it.isNotEmpty() }
                .map { runCatching { URI("x:/$it").path.removePrefix("/") }.getOrDefault(it) }
            // Server supplied names are untrusted: reject anything that would not be a valid single name.
            var fsPath = FsPath(id, "/")
            var valid = true
            for (s in segments) {
                fsPath = runCatching { fsPath.child(s) }.getOrElse { valid = false; fsPath }
                if (!valid) break
            }
            if (!valid) continue
            val prop = (0 until r.childNodes.length).map { r.childNodes.item(it) }
                .filterIsInstance<Element>()
                .filter { it.localName == "propstat" && it.child("status")?.textContent?.contains(" 200") != false }
                .mapNotNull { it.child("prop") }
                .firstOrNull() ?: continue
            val isDir = prop.child("resourcetype")?.child("collection") != null
            val size = prop.child("getcontentlength")?.textContent?.trim()?.toLongOrNull() ?: 0
            val modified = prop.child("getlastmodified")?.textContent?.trim()?.let { parseHttpDate(it) } ?: 0
            val type = prop.child("getcontenttype")?.textContent?.trim()?.takeIf { it.isNotEmpty() }
            out += FileEntry(
                path = fsPath,
                type = if (isDir) EntryType.DIRECTORY else EntryType.FILE,
                size = if (isDir) 0 else size,
                lastModified = modified,
                mimeType = type,
            )
        }
        return out
    }

    private fun Element.child(localName: String): Element? {
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n is Element && n.localName == localName && n.namespaceURI == DAV) return n
        }
        return null
    }

    private fun parseHttpDate(s: String): Long = runCatching {
        ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrDefault(0)

    // --- FileSystem --------------------------------------------------------------------------

    override suspend fun stat(path: String, followLinks: Boolean): FileEntry {
        val entries = propfind(path, 0)
        return entries.firstOrNull { it.path.path == path } ?: entries.firstOrNull()?.copy(path = FsPath(id, path))
            ?: throw FsException.NotFound(path)
    }

    override suspend fun list(path: String): List<FileEntry> {
        val entries = propfind(path, 1)
        val self = entries.firstOrNull { it.path.path == path } ?: stat(path)
        if (!self.isDirectory) throw FsException.NotADirectory(path)
        return entries.filter { it.path.path != path && it.path.parent?.path == path }
    }

    override suspend fun openRead(path: String, offset: Long): InputStream {
        val builder = Request.Builder().url(url(path)).get()
        if (offset > 0) builder.header("Range", "bytes=$offset-")
        val response = execute(builder.build())
        if (response.code == 416) {
            response.close()
            return java.io.ByteArrayInputStream(ByteArray(0))
        }
        if (!response.isSuccessful) {
            response.close()
            val error = statusError(response.code, path)
            if (error is FsException.Generic && response.code == 405) throw FsException.IsADirectory(path)
            throw error
        }
        val raw = response.body.byteStream()
        // A server that ignores Range answers 200 with the whole file: skip to the offset ourselves.
        if (offset > 0 && response.code == 200) {
            withContext(Dispatchers.IO) {
                var left = offset
                while (left > 0) {
                    val n = raw.skip(left)
                    if (n <= 0) { if (raw.read() < 0) break else left-- } else left -= n
                }
            }
        }
        return object : FilterInputStream(raw) {
            override fun read(): Int = io { super.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = io { super.read(b, off, len) }
            override fun close() { runCatching { response.close() } }
        }
    }

    /**
     * Streams the upload with chunked transfer encoding while the caller writes. The request runs
     * on OkHttp's dispatcher; closing the stream waits for the server's answer and reports errors.
     */
    override suspend fun openWrite(path: String, mode: WriteMode): OutputStream {
        if (mode == WriteMode.APPEND) throw FsException.Unsupported("append")
        val existing = runCatching { stat(path) }.getOrNull()
        if (existing?.isDirectory == true) throw FsException.IsADirectory(path)
        if (mode == WriteMode.CREATE_NEW && existing != null) throw FsException.AlreadyExists(path)
        if (existing == null) {
            val parent = path.substringBeforeLast('/').ifEmpty { "/" }
            val p = runCatching { stat(parent) }.getOrNull() ?: throw FsException.NotFound(parent)
            if (!p.isDirectory) throw FsException.NotADirectory(parent)
        }
        val pipe = Pipe(256 * 1024)
        val body = object : RequestBody() {
            override fun contentType() = OCTET
            override fun contentLength() = -1L
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                sink.writeAll(pipe.source)
            }
        }
        val request = Request.Builder().url(url(path)).put(body).apply {
            if (mode == WriteMode.CREATE_NEW) header("If-None-Match", "*")
        }.build()
        val result = CompletableFuture<Response>()
        val call = client.newCall(request)
        // Once the request has ended nobody reads the pipe any more: cancel it, or a writer blocked
        // on a full pipe would wait forever (server gone mid-upload).
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { result.completeExceptionally(e); pipe.cancel() }
            override fun onResponse(call: Call, response: Response) { result.complete(response); pipe.cancel() }
        })
        val sink = pipe.sink.buffer()
        return object : OutputStream() {
            private var closed = false
            override fun write(b: Int) = io { failIfDone(); reportingEnd { sink.writeByte(b) }; Unit }
            override fun write(b: ByteArray, off: Int, len: Int) = io { failIfDone(); reportingEnd { sink.write(b, off, len) }; Unit }
            override fun flush() = io { reportingEnd { sink.flush() } }

            /** A write that fails because the request ended reports why the request ended. */
            private inline fun reportingEnd(block: () -> Unit) {
                try {
                    block()
                } catch (e: IOException) {
                    if (result.isDone) finish()
                    throw e
                }
            }

            /** The server may answer early (e.g. 401/507) while we still write. */
            private fun failIfDone() {
                if (result.isDone) finish()
            }

            private fun finish() {
                val response = try {
                    result.get(config.readTimeoutMillis.toLong() * 4, TimeUnit.MILLISECONDS)
                } catch (e: ExecutionException) {
                    throw mapError(e.cause ?: e)
                }
                response.use { if (!it.isSuccessful) throw statusError(it.code, path) }
                if (!closed) throw FsException.Generic("Upload ended early")
            }

            override fun close() {
                if (closed) return
                closed = true
                try {
                    io { reportingEnd { sink.close() } }
                    finish()
                } catch (e: Throwable) {
                    call.cancel()
                    throw e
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

    override suspend fun createDirectory(path: String) {
        // RFC 4918 says MKCOL on an existing collection fails with 405, but some servers (rclone)
        // answer 201 and leave it alone. Check first so callers can rely on AlreadyExists.
        if (exists(path)) throw FsException.AlreadyExists(path)
        val response = execute(Request.Builder().url(dirUrl(path)).method("MKCOL", null).build())
        response.use {
            when {
                it.isSuccessful -> Unit
                it.code == 405 -> throw FsException.AlreadyExists(path)
                it.code == 409 -> throw FsException.NotFound(path.substringBeforeLast('/').ifEmpty { "/" })
                else -> throw statusError(it.code, path)
            }
        }
    }

    override suspend fun delete(path: String) {
        val entry = stat(path)
        // WebDAV DELETE on a collection is recursive; the contract requires refusing non-empty folders.
        if (entry.isDirectory && list(path).isNotEmpty()) throw FsException.DirectoryNotEmpty(path)
        val target = if (entry.isDirectory) dirUrl(path) else url(path)
        execute(Request.Builder().url(target).delete().build()).check(path) { }
    }

    private suspend fun moveOrCopy(method: String, from: String, to: String, replace: Boolean) {
        val entry = stat(from)
        val caseOnly = from.equals(to, ignoreCase = true) && from != to
        if (!replace && !caseOnly && runCatching { stat(to) }.isSuccess) throw FsException.AlreadyExists(to)
        val src = if (entry.isDirectory) dirUrl(from) else url(from)
        val dst = if (entry.isDirectory) dirUrl(to) else url(to)
        val request = Request.Builder().url(src).method(method, null)
            .header("Destination", dst.toString())
            .header("Overwrite", if (replace) "T" else "F")
            .header("Depth", if (method == "COPY" && !entry.isDirectory) "0" else "infinity")
            .build()
        execute(request).use {
            when {
                it.isSuccessful -> Unit
                it.code == 412 -> throw FsException.AlreadyExists(to)
                it.code == 409 -> throw FsException.NotFound(to.substringBeforeLast('/').ifEmpty { "/" })
                else -> throw statusError(it.code, from)
            }
        }
    }

    override suspend fun rename(from: String, to: String, replace: Boolean) = moveOrCopy("MOVE", from, to, replace)

    override suspend fun copyFile(from: String, to: String, replace: Boolean) = moveOrCopy("COPY", from, to, replace)

    override fun close() {
        client.connectionPool.evictAll()
    }

    private companion object {
        const val DAV = "DAV:"
        val XML = "application/xml; charset=utf-8".toMediaType()
        val OCTET = "application/octet-stream".toMediaType()
        const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:getcontenttype/></d:prop></d:propfind>"""
    }
}
