/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.remote

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * Self-signed certificates generated at test time. Nothing here is ever written to the repository;
 * key stores go to temp files that the tests delete.
 */
object TestCertificates {
    const val STORE_PASSWORD = "testpass"

    class Generated(val keyPair: KeyPair, val certificate: X509Certificate) {
        fun keyStore(): KeyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("server", keyPair.private, STORE_PASSWORD.toCharArray(), arrayOf(certificate))
        }

        fun writeKeyStore(): File = File.createTempFile("test-server", ".p12").apply {
            deleteOnExit()
            outputStream().use { keyStore().store(it, STORE_PASSWORD.toCharArray()) }
        }

        fun serverSslContext(): SSLContext {
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(keyStore(), STORE_PASSWORD.toCharArray())
            return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        }
    }

    fun selfSigned(cn: String = "localhost"): Generated {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val name = X500Name("CN=$cn")
        val builder = JcaX509v3CertificateBuilder(
            name, BigInteger.valueOf(now), Date(now - 60_000), Date(now + 86_400_000L), name, kp.public,
        ).addExtension(
            Extension.subjectAlternativeName, false,
            GeneralNames(arrayOf(GeneralName(GeneralName.dNSName, "localhost"), GeneralName(GeneralName.iPAddress, "127.0.0.1"))),
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        return Generated(kp, cert)
    }
}
