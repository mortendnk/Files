/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.remote

import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.security.Fingerprints
import one.mortendnk.files.core.security.TrustPolicy
import one.mortendnk.files.core.security.TrustVerdict
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Certificate validation for FTPS and WebDAV over HTTPS.
 *
 * 1. The system trust store decides first, including hostname verification (endpoint
 *    identification). A valid, publicly trusted certificate is accepted as usual.
 * 2. Otherwise (self-signed, private CA, expired, hostname mismatch) the certificate is accepted only
 *    if the user accepted exactly this leaf certificate for this host and port before (pinning by
 *    SHA-256 of the DER encoding).
 * 3. Anything else fails the handshake; [problem] then describes the certificate so that the UI can
 *    show subject, issuer, validity and fingerprint and let the user decide. Nothing is accepted
 *    silently, and a changed certificate is reported with the fingerprint stored before.
 */
class TofuTrustManager(
    private val host: String,
    private val storedSha256: String?,
    private val system: X509ExtendedTrustManager = systemTrustManager(),
) : X509ExtendedTrustManager() {

    @Volatile
    var problem: FsException.CertificateUntrusted? = null
        private set

    private fun decide(chain: Array<out X509Certificate>, systemCheck: () -> Unit) {
        if (chain.isEmpty()) throw CertificateException("Empty certificate chain")
        try {
            systemCheck()
            return
        } catch (e: CertificateException) {
            val leaf = chain[0]
            val fingerprint = Fingerprints.certificateSha256(leaf)
            when (TrustPolicy.verifyCertificate(storedSha256, fingerprint)) {
                // Pinned by the user: accepted even if expired or issued for another name, because the
                // user confirmed exactly this certificate (typical for NAS appliances).
                TrustVerdict.Trusted -> return
                else -> {
                    problem = FsException.CertificateUntrusted(
                        host = host,
                        sha256Fingerprint = fingerprint,
                        subject = leaf.subjectX500Principal.name,
                        issuer = leaf.issuerX500Principal.name,
                        notAfter = leaf.notAfter.time,
                        previousFingerprint = storedSha256,
                        cause = e,
                    )
                    throw e
                }
            }
        }
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String, socket: Socket?) =
        decide(chain) { system.checkServerTrusted(chain, authType, socket) }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String, engine: SSLEngine?) =
        decide(chain) { system.checkServerTrusted(chain, authType, engine) }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) =
        decide(chain) { system.checkServerTrusted(chain, authType) }

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String, socket: Socket?) =
        throw CertificateException("Client certificates are not accepted")

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String, engine: SSLEngine?) =
        throw CertificateException("Client certificates are not accepted")

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
        throw CertificateException("Client certificates are not accepted")

    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers

    /** True if [leaf] is the certificate the user pinned (used to skip hostname checks for it). */
    fun isPinned(leaf: X509Certificate?): Boolean =
        leaf != null && storedSha256 != null &&
            storedSha256.equals(Fingerprints.certificateSha256(leaf), ignoreCase = true)

    fun sslContext(): SSLContext = SSLContext.getInstance("TLS").apply { init(null, arrayOf(this@TofuTrustManager), null) }

    companion object {
        fun systemTrustManager(): X509ExtendedTrustManager {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            return tmf.trustManagers.filterIsInstance<X509ExtendedTrustManager>().first()
        }
    }
}
