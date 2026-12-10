/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.webdav

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.Buffer
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64

/**
 * A small, strict WebDAV server for JVM tests: PROPFIND (depth 0/1), GET with Range, PUT with
 * If-None-Match, MKCOL, DELETE, MOVE and COPY with Overwrite, plus Basic or Digest authentication.
 * Real servers (rclone, Apache mod_dav) are covered by the Docker based tests in CI.
 */
/**
 * @param slashRedirect behave like Apache mod_dir: a collection addressed without trailing slash
 *   is answered with 301 to the same URL plus "/".
 */
class FakeDavServer(private val auth: Auth = Auth.DIGEST, private val slashRedirect: Boolean = false) : Dispatcher() {

    enum class Auth { NONE, BASIC, DIGEST }

    val server = MockWebServer().also { it.dispatcher = this }
    private val files = HashMap<String, ByteArray>()
    private val dirs = HashSet<String>().apply { add("/") }
    private val modified = HashMap<String, Long>()
    private val nonce = "testnonce" + System.nanoTime()
    val basePath = "/dav"

    fun start() = server.start()
    fun shutdown() = server.close()

    private fun path(url: HttpUrl): String? {
        val segs = url.pathSegments.filter { it.isNotEmpty() }
        if (segs.firstOrNull() != "dav") return null
        return "/" + segs.drop(1).joinToString("/")
    }

    private fun parent(p: String) = p.substringBeforeLast('/').ifEmpty { "/" }

    private fun authorized(r: RecordedRequest): Boolean {
        val h = r.headers["Authorization"] ?: return auth == Auth.NONE
        return when (auth) {
            Auth.NONE -> true
            Auth.BASIC -> h == "Basic " + Base64.getEncoder().encodeToString("testuser:testpass".toByteArray())
            Auth.DIGEST -> {
                val c = HttpAuthenticator.parseChallenge(h)
                fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
                val ha1 = md5("testuser:files-test:testpass")
                val ha2 = md5("${r.method}:${c.params["uri"]}")
                val expected = md5("$ha1:${c.params["nonce"]}:${c.params["nc"]}:${c.params["cnonce"]}:${c.params["qop"]}:$ha2")
                c.scheme == "Digest" && c.params["username"] == "testuser" && c.params["nonce"] == nonce &&
                    c.params["uri"] == r.target && c.params["response"] == expected
            }
        }
    }

    private fun status(code: Int) = MockResponse.Builder().code(code).build()

    override fun dispatch(request: RecordedRequest): MockResponse {
        if (!authorized(request)) {
            val challenge = when (auth) {
                Auth.BASIC -> "Basic realm=\"files-test\""
                else -> "Digest realm=\"files-test\", qop=\"auth\", nonce=\"$nonce\", algorithm=MD5"
            }
            return MockResponse.Builder().code(401).addHeader("WWW-Authenticate", challenge).build()
        }
        val p = path(request.url) ?: return status(404)
        // All state is only touched under this lock.
        return synchronized(this) {
            if (slashRedirect && p != "/" && p in dirs && !request.url.encodedPath.endsWith("/")) {
                return@synchronized MockResponse.Builder().code(301)
                    .addHeader("Location", request.url.newBuilder().addPathSegment("").build().toString()).build()
            }
            when (request.method) {
                "PROPFIND" -> propfind(p, request.headers["Depth"] ?: "1")
                "GET" -> get(p, request.headers["Range"])
                "PUT" -> put(p, request)
                "MKCOL" -> when {
                    p in dirs || p in files -> status(405)
                    parent(p) !in dirs -> status(409)
                    else -> { dirs += p; modified[p] = System.currentTimeMillis(); status(201) }
                }
                "DELETE" -> delete(p)
                "MOVE", "COPY" -> moveCopy(request, p)
                else -> status(405)
            }
        }
    }

    private fun exists(p: String) = p in dirs || p in files

    private fun propfind(p: String, depth: String): MockResponse {
        if (!exists(p)) return status(404)
        val entries = mutableListOf(p)
        if (depth == "1" && p in dirs) {
            val prefix = if (p == "/") "/" else "$p/"
            entries += (dirs + files.keys).filter { it != p && it.startsWith(prefix) && !it.removePrefix(prefix).contains('/') }
        }
        val xml = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?><D:multistatus xmlns:D=\"DAV:\">")
            for (e in entries) {
                val url = server.url(basePath).newBuilder().apply { e.split('/').filter { it.isNotEmpty() }.forEach { addPathSegment(it) } }
                    .apply { if (e in dirs) addPathSegment("") }.build()
                append("<D:response><D:href>").append(url.encodedPath).append("</D:href><D:propstat><D:prop>")
                if (e in dirs) append("<D:resourcetype><D:collection/></D:resourcetype>") else {
                    append("<D:resourcetype/><D:getcontentlength>").append(files[e]!!.size).append("</D:getcontentlength>")
                }
                val m = modified[e] ?: 0L
                append("<D:getlastmodified>")
                append(DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(m).atOffset(ZoneOffset.UTC)))
                append("</D:getlastmodified></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
            }
            append("</D:multistatus>")
        }
        return MockResponse.Builder().code(207).addHeader("Content-Type", "application/xml; charset=utf-8").body(xml).build()
    }

    private fun get(p: String, range: String?): MockResponse {
        if (p in dirs) return status(405)
        val data = files[p] ?: return status(404)
        if (range != null) {
            val start = range.removePrefix("bytes=").substringBefore('-').toLong()
            if (start >= data.size && data.isNotEmpty()) return status(416)
            val part = data.copyOfRange(start.toInt().coerceAtMost(data.size), data.size)
            return MockResponse.Builder().code(206)
                .addHeader("Content-Range", "bytes $start-${data.size - 1}/${data.size}")
                .body(Buffer().write(part)).build()
        }
        return MockResponse.Builder().code(200).body(Buffer().write(data)).build()
    }

    private fun put(p: String, r: RecordedRequest): MockResponse {
        if (p in dirs) return status(405)
        if (parent(p) !in dirs) return status(409)
        if (r.headers["If-None-Match"] == "*" && p in files) return status(412)
        val created = p !in files
        files[p] = r.body?.toByteArray() ?: ByteArray(0)
        modified[p] = System.currentTimeMillis()
        return status(if (created) 201 else 204)
    }

    private fun delete(p: String): MockResponse {
        if (!exists(p)) return status(404)
        val prefix = "$p/"
        files.keys.removeIf { it == p || it.startsWith(prefix) }
        dirs.removeIf { it == p || it.startsWith(prefix) }
        return status(204)
    }

    private fun moveCopy(r: RecordedRequest, from: String): MockResponse {
        if (!exists(from)) return status(404)
        val dest = r.headers["Destination"] ?: return status(400)
        val to = path(dest.toHttpUrl()) ?: return status(502)
        if (parent(to) !in dirs) return status(409)
        val overwrite = r.headers["Overwrite"] != "F"
        val existed = exists(to) && !from.equals(to, ignoreCase = true)
        if (existed && !overwrite) return status(412)
        if (existed) delete(to)
        val prefix = "$from/"
        val fileMoves = files.filterKeys { it == from || it.startsWith(prefix) }
        val dirMoves = dirs.filter { it == from || it.startsWith(prefix) }
        if (r.method == "MOVE") delete(from)
        for ((k, v) in fileMoves) { val n = to + k.removePrefix(from); files[n] = v.copyOf(); modified[n] = System.currentTimeMillis() }
        for (d in dirMoves) dirs += to + d.removePrefix(from)
        return status(if (existed) 204 else 201)
    }
}
