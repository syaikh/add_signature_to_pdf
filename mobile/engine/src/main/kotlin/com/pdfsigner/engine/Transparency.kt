package com.pdfsigner.engine

/**
 * Port of `src/core/transparency.py` (`make_transparent`).
 *
 * The numpy implementation works on uint8 arrays: `white_threshold - c`
 * WRAPS on unsigned overflow, so a fade-zone channel above the threshold
 * contributes a large positive distance instead of a negative one. The
 * Kotlin port reproduces the wrap explicitly with `and 0xFF`.
 *
 * @param rgb row-major RGB bytes (width*height*3)
 * @return alpha channel (width*height, 0 = transparent)
 */
internal object Transparency {

    fun alphaOf(
        rgb: ByteArray,
        width: Int,
        height: Int,
        whiteThreshold: Int = 240,
        alphaSoftness: Int = 10,
    ): ByteArray {
        val n = width * height
        val alpha = ByteArray(n) { 0xFF.toByte() }
        for (i in 0 until n) {
            val r = rgb[i * 3].toInt() and 0xFF
            val g = rgb[i * 3 + 1].toInt() and 0xFF
            val b = rgb[i * 3 + 2].toInt() and 0xFF

            val whiteMask = r >= whiteThreshold && g >= whiteThreshold && b >= whiteThreshold
            if (whiteMask) {
                alpha[i] = 0
                continue
            }
            val fadeZone =
                r >= whiteThreshold - alphaSoftness &&
                    g >= whiteThreshold - alphaSoftness &&
                    b >= whiteThreshold - alphaSoftness
            if (fadeZone) {
                // numpy uint8 wrap: (t - c) computed in 0..255 with wraparound
                val dr = (whiteThreshold - r) and 0xFF
                val dg = (whiteThreshold - g) and 0xFF
                val db = (whiteThreshold - b) and 0xFF
                val fadeDistance = minOf(dr, dg, db)
                var a = (fadeDistance * 255) / alphaSoftness
                if (a > 255) a = 255
                alpha[i] = a.toByte()
            }
        }
        return alpha
    }

    /** White-background signature + alpha as an RGBA byte array (parity input). */
    fun makeTransparentRgb(
        rgb: ByteArray,
        width: Int,
        height: Int,
        whiteThreshold: Int = 240,
        alphaSoftness: Int = 10,
    ): ByteArray {
        val alpha = alphaOf(rgb, width, height, whiteThreshold, alphaSoftness)
        val out = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            out[i * 4] = rgb[i * 3]
            out[i * 4 + 1] = rgb[i * 3 + 1]
            out[i * 4 + 2] = rgb[i * 3 + 2]
            out[i * 4 + 3] = alpha[i]
        }
        return out
    }
}
