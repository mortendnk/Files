/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.cleanup

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DHashTest {
    private fun gradient(reverse: Boolean, noise: Int = 0) = IntArray(72) { i ->
        val x = i % 9
        (if (reverse) 255 - x * 25 else x * 25) + (if (noise != 0 && i % 7 == 0) noise else 0)
    }

    @Test
    fun identicalImagesHaveDistanceZero() {
        assertThat(DHash.distance(DHash.of(gradient(false)), DHash.of(gradient(false)))).isEqualTo(0)
    }

    @Test
    fun oppositeGradientsDifferInEveryBit() {
        assertThat(DHash.distance(DHash.of(gradient(false)), DHash.of(gradient(true)))).isEqualTo(64)
    }

    @Test
    fun smallNoiseKeepsImagesClose() {
        val d = DHash.distance(DHash.of(gradient(true)), DHash.of(gradient(true, noise = 30)))
        assertThat(d).isAtMost(10)
    }

    @Test
    fun clusteringIsTransitiveAndDropsSingletons() {
        val items = listOf("a" to 0b0000L, "b" to 0b0001L, "c" to 0b0011L, "far" to -1L)
        val groups = DHash.cluster(items, { it.second }, maxDistance = 1)
        assertThat(groups.map { g -> g.map { it.first }.sorted() }).containsExactly(listOf("a", "b", "c"))
    }
}
