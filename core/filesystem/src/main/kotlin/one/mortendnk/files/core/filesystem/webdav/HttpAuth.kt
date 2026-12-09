/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.webdav

import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.Credentials as OkCredentials
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

/**
 * Answers HTTP Basic and Digest (RFC 7616: MD5, SHA-256, qop=auth) challenges.
 *
 * Basic sends the password base64 encoded, i.e. readable on the wire: it is only answered over
 * HTTPS unless [allowBasicOverHttp] is set (the user confirmed the warning for this connection).
 * Every challenge is answered at most once per request, so a wrong password fails fast with 401
 * instead of looping.
 */
internal class HttpAuthenticator(
    private val username: String,
    private val password: CharArray,
    private val allowBasicOverHttp: Boolean,
) : Authenticator, Interceptor {

    private val nonceCount = AtomicInteger(0)
    private val random = SecureRandom()

    /** The last challenge that was answered, reused so that requests carry credentials up front. */
    @Volatile
    private var accepted: Challenge? = null

    /**
     * Adds credentials before the server asks, once a challenge is known. Required for streamed
     * uploads, whose body cannot be sent a second time after a 401.
     */
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val c = accepted
        if (c == null || request.header("Authorization") != null) return chain.proceed(request)
        val header = answer(c, request) ?: return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("Authorization", header).build())
    }

    override fun authenticate(route: Route?, response: Response): Request? {
        val challenges = response.headers("WWW-Authenticate").map(::parseChallenge)
        val stale = challenges.any { it.params["stale"].equals("true", ignoreCase = true) }
        // Already answered and not just an expired nonce: the credentials are wrong; fail fast.
        if (response.request.header("Authorization") != null && !stale) return null
        if (response.priorResponse?.priorResponse != null) return null
        if (response.request.body?.isOneShot() == true) return null
        val c = challenges.firstOrNull { it.scheme.equals("Digest", true) && it.algorithm() != null }
            ?: challenges.firstOrNull { it.scheme.equals("Basic", true) }
            ?: return null
        val header = answer(c, response.request) ?: return null
        accepted = c
        return response.request.newBuilder().header("Authorization", header).build()
    }

    private fun answer(c: Challenge, request: Request): String? = when {
        c.scheme.equals("Digest", true) -> digest(c, request)
        c.scheme.equals("Basic", true) && (request.isHttps || allowBasicOverHttp) ->
            OkCredentials.basic(username, String(password), Charsets.UTF_8)
        else -> null
    }

    data class Challenge(val scheme: String, val params: Map<String, String>) {
        fun algorithm(): String? = when ((params["algorithm"] ?: "MD5").uppercase()) {
            "MD5", "MD5-SESS" -> "MD5"
            "SHA-256", "SHA-256-SESS" -> "SHA-256"
            else -> null
        }
        val sess: Boolean get() = params["algorithm"]?.endsWith("-sess", ignoreCase = true) == true
    }

    private fun digest(c: Challenge, request: Request): String {
        val alg = c.algorithm()!!
        val realm = c.params["realm"].orEmpty()
        val nonce = c.params["nonce"].orEmpty()
        val qop = c.params["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        val uri = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
        val cnonce = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val nc = "%08x".format(nonceCount.incrementAndGet())
        fun h(s: String) = MessageDigest.getInstance(alg).digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        var ha1 = h("$username:$realm:${String(password)}")
        if (c.sess) ha1 = h("$ha1:$nonce:$cnonce")
        val ha2 = h("${request.method}:$uri")
        val response = if (qop != null) h("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else h("$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=\"").append(quote(username)).append("\", realm=\"").append(quote(realm))
            append("\", nonce=\"").append(quote(nonce)).append("\", uri=\"").append(quote(uri))
            append("\", response=\"").append(response).append('"')
            c.params["algorithm"]?.let { append(", algorithm=").append(it) }
            c.params["opaque"]?.let { append(", opaque=\"").append(quote(it)).append('"') }
            if (qop != null) append(", qop=").append(qop).append(", nc=").append(nc).append(", cnonce=\"").append(cnonce).append('"')
        }
    }

    private fun quote(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        /** Parses `Scheme k=v, k="quoted, value"`. */
        fun parseChallenge(header: String): Challenge {
            val scheme = header.substringBefore(' ').trim()
            val rest = header.substringAfter(' ', "")
            val params = HashMap<String, String>()
            var i = 0
            while (i < rest.length) {
                while (i < rest.length && (rest[i] == ',' || rest[i].isWhitespace())) i++
                val eq = rest.indexOf('=', i)
                if (eq < 0) break
                val key = rest.substring(i, eq).trim().lowercase()
                i = eq + 1
                val value = StringBuilder()
                if (i < rest.length && rest[i] == '"') {
                    i++
                    while (i < rest.length && rest[i] != '"') {
                        if (rest[i] == '\\' && i + 1 < rest.length) i++
                        value.append(rest[i]); i++
                    }
                    i++
                } else {
                    while (i < rest.length && rest[i] != ',') { value.append(rest[i]); i++ }
                }
                params[key] = value.toString().trim()
            }
            return Challenge(scheme, params)
        }
    }
}
