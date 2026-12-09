/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.connections

import one.mortendnk.files.core.database.KnownHostKeyEntity
import one.mortendnk.files.core.database.TrustDao
import one.mortendnk.files.core.database.TrustedCertificateEntity
import one.mortendnk.files.core.security.TrustStore
import javax.inject.Inject
import javax.inject.Singleton

/** User trust decisions (SSH host keys, TLS certificates), persisted in Room. */
@Singleton
class RoomTrustStore @Inject constructor(private val dao: TrustDao) : TrustStore {
    override suspend fun hostKeyFingerprints(host: String, port: Int): Map<String, String> =
        dao.hostKeys(host.lowercase(), port).associate { it.keyType to it.fingerprint }

    override suspend fun acceptHostKey(host: String, port: Int, keyType: String, fingerprint: String) =
        dao.saveHostKey(KnownHostKeyEntity(host.lowercase(), port, keyType, fingerprint))

    override suspend fun certificateFingerprint(host: String, port: Int): String? =
        dao.certificate(host.lowercase(), port)?.sha256

    override suspend fun acceptCertificate(host: String, port: Int, sha256: String, subject: String, notAfter: Long) =
        dao.saveCertificate(TrustedCertificateEntity(host.lowercase(), port, sha256, subject, notAfter))

    suspend fun forget(host: String, port: Int) {
        dao.forgetHostKeys(host.lowercase(), port)
        dao.forgetCertificate(host.lowercase(), port)
    }
}
