/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.common

import java.util.Locale
import kotlin.math.abs

/** Human readable byte sizes with decimal (SI) units. */
object ByteFormat {
    private val units = arrayOf("B", "kB", "MB", "GB", "TB", "PB")

    /**
     * Formats [bytes] with base 1000 (matching Android's [android.text.format.Formatter] since API 26,
     * so sizes shown here agree with the system settings app).
     */
    fun format(bytes: Long, locale: Locale = Locale.getDefault()): String {
        if (bytes < 0) return "–"
        if (bytes < 1000) return "$bytes B"
        var value = bytes.toDouble()
        var unit = 0
        while (abs(value) >= 1000 && unit < units.lastIndex) {
            value /= 1000
            unit++
        }
        val pattern = if (value < 10) "%.2f %s" else if (value < 100) "%.1f %s" else "%.0f %s"
        return String.format(locale, pattern, value, units[unit])
    }
}

/** Hex encoding helpers used for checksums and fingerprints. */
object Hex {
    private val digits = "0123456789abcdef".toCharArray()

    fun encode(bytes: ByteArray, separator: String = ""): String {
        val sb = StringBuilder(bytes.size * (2 + separator.length))
        bytes.forEachIndexed { i, b ->
            if (i > 0 && separator.isNotEmpty()) sb.append(separator)
            val v = b.toInt() and 0xff
            sb.append(digits[v ushr 4]).append(digits[v and 0x0f])
        }
        return sb.toString()
    }
}
