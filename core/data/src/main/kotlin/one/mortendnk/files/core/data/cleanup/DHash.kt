/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.cleanup

/**
 * Difference hash: the image scaled to 9×8 grey pixels, one bit per horizontal neighbour pair
 * (left brighter than right). Similar images differ in few bits (Hamming distance).
 */
object DHash {
    /** [grey] holds 9×8 luminance values, row by row. */
    fun of(grey: IntArray): Long {
        require(grey.size == 72)
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                if (grey[y * 9 + x] > grey[y * 9 + x + 1]) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }

    fun distance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** ARGB pixels of a 9×8 bitmap to luminance. */
    fun luminance(argb: IntArray): IntArray = IntArray(argb.size) { i ->
        val p = argb[i]
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        (r * 299 + g * 587 + b * 114) / 1000
    }

    /**
     * Groups hashes whose distance to some member is at most [maxDistance] (single linkage via
     * union-find). O(n²) comparisons, fine for tens of thousands of photos.
     */
    fun <T> cluster(items: List<T>, hash: (T) -> Long, maxDistance: Int): List<List<T>> {
        val parent = IntArray(items.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        val hashes = LongArray(items.size) { hash(items[it]) }
        for (i in items.indices) for (j in i + 1 until items.size) {
            if (distance(hashes[i], hashes[j]) <= maxDistance) {
                val a = find(i); val b = find(j)
                if (a != b) parent[a] = b
            }
        }
        return items.indices.groupBy { find(it) }.values.filter { it.size > 1 }.map { g -> g.map { items[it] } }
    }
}
