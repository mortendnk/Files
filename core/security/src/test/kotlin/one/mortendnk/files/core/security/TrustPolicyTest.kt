/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.security

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TrustPolicyTest {
    @Test
    fun unknownHostKey() {
        assertThat(TrustPolicy.verifyHostKey(emptyMap(), "ssh-ed25519", "SHA256:a")).isEqualTo(TrustVerdict.Unknown)
    }

    @Test
    fun matchingHostKey() {
        assertThat(TrustPolicy.verifyHostKey(mapOf("ssh-ed25519" to "SHA256:a"), "ssh-ed25519", "SHA256:a"))
            .isEqualTo(TrustVerdict.Trusted)
    }

    @Test
    fun changedHostKeyIsNeverTrusted() {
        assertThat(TrustPolicy.verifyHostKey(mapOf("ssh-ed25519" to "SHA256:a"), "ssh-ed25519", "SHA256:b"))
            .isEqualTo(TrustVerdict.Changed("SHA256:a"))
    }

    @Test
    fun otherKeyTypeIsUnknownNotChanged() {
        assertThat(TrustPolicy.verifyHostKey(mapOf("ssh-ed25519" to "SHA256:a"), "ecdsa-sha2-nistp256", "SHA256:b"))
            .isEqualTo(TrustVerdict.Unknown)
    }

    @Test
    fun certificates() {
        assertThat(TrustPolicy.verifyCertificate(null, "aa")).isEqualTo(TrustVerdict.Unknown)
        assertThat(TrustPolicy.verifyCertificate("AA:bb", "aa:BB")).isEqualTo(TrustVerdict.Trusted)
        assertThat(TrustPolicy.verifyCertificate("aa", "bb")).isEqualTo(TrustVerdict.Changed("aa"))
    }

    @Test
    fun sshFingerprintFormat() {
        assertThat(Fingerprints.sshSha256(byteArrayOf(1, 2, 3))).isEqualTo("SHA256:A5BYxvLAy0ksUzsKTRTvd8wPeKvMztUofYShogEc+4E")
    }
}
