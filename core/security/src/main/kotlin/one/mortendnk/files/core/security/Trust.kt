/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.security

import java.security.MessageDigest
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Base64

/** Outcome of comparing a presented key/certificate with what the user accepted before. */
sealed interface TrustVerdict {
    data object Trusted : TrustVerdict
    data object Unknown : TrustVerdict
    data class Changed(val storedFingerprint: String) : TrustVerdict
}

/** Stored trust decisions, implemented on top of Room in core:data. */
interface TrustStore {
    suspend fun hostKeyFingerprints(host: String, port: Int): Map<String, String>
    suspend fun acceptHostKey(host: String, port: Int, keyType: String, fingerprint: String)
    suspend fun certificateFingerprint(host: String, port: Int): String?
    suspend fun acceptCertificate(host: String, port: Int, sha256: String, subject: String, notAfter: Long)
}

object Fingerprints {
    /** OpenSSH style "SHA256:<base64 without padding>" of the public key blob. */
    fun sshSha256(encodedKeyBlob: ByteArray): String =
        "SHA256:" + Base64.getEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(encodedKeyBlob))

    /** Lowercase hex SHA-256 of a certificate's DER encoding, colon separated pairs. */
    fun certificateSha256(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .joinToString(":") { "%02x".format(it) }

    @Suppress("unused")
    fun describe(key: PublicKey): String = key.algorithm
}

object TrustPolicy {
    /**
     * Host keys: trusted only if exactly this fingerprint was accepted for this host, port and key
     * type. A different fingerprint for the same key type is reported as changed (possible
     * man-in-the-middle) and must never be accepted silently.
     */
    fun verifyHostKey(stored: Map<String, String>, keyType: String, fingerprint: String): TrustVerdict {
        val known = stored[keyType]
        return when {
            known == null -> TrustVerdict.Unknown
            known == fingerprint -> TrustVerdict.Trusted
            else -> TrustVerdict.Changed(known)
        }
    }

    fun verifyCertificate(stored: String?, fingerprint: String): TrustVerdict = when {
        stored == null -> TrustVerdict.Unknown
        stored.equals(fingerprint, ignoreCase = true) -> TrustVerdict.Trusted
        else -> TrustVerdict.Changed(stored)
    }
}
