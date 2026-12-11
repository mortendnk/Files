/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.remote

import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

object CryptoProviders {
    /**
     * Android ships a stripped provider named "BC" that lacks algorithms sshj needs (ed25519,
     * curve25519, some ciphers). Replace it with the full BouncyCastle once per process.
     * Called by the SFTP and SMB providers when they are created, so app start-up does not pay
     * for loading BouncyCastle.
     */
    @Synchronized
    fun install() {
        val current = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
        if (current is BouncyCastleProvider) return
        if (current != null) Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
        Security.addProvider(BouncyCastleProvider())
    }
}
