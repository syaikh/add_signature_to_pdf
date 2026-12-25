package com.pdfsigner.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * M2 parity for `make_transparent` — the golden (dump_golden.py, which
 * calls the real numpy implementation) locks the uint8 wrap behaviour:
 * a fade-zone channel ABOVE white_threshold wraps on subtraction instead
 * of going negative, e.g. (235,245,250) at t=240/s=10 yields alpha=127
 * where signed math would yield 0.
 */
class TransparencyTest {

    private fun golden(): JValue {
        val stream = javaClass.getResourceAsStream("/golden/transparency.json")
            ?: error("missing golden resource /golden/transparency.json")
        return Json.parse(stream.readBytes().decodeToString())
    }

    @Test
    fun probePixelsMatchNumpyGolden() {
        val g = golden()
        val threshold = g["threshold"].num().toInt()
        val softness = g["softness"].num().toInt()

        val pixels = g["pixels"].arr()
        val expected = g["expected_rgba"].arr()
        assertEquals(10, pixels.size)

        val rgb = ByteArray(pixels.size * 3)
        pixels.forEachIndexed { i, p ->
            val c = p.arr()
            rgb[i * 3] = c[0].num().toInt().toByte()
            rgb[i * 3 + 1] = c[1].num().toInt().toByte()
            rgb[i * 3 + 2] = c[2].num().toInt().toByte()
        }

        val rgba = Transparency.makeTransparentRgb(rgb, pixels.size, 1, threshold, softness)
        for (i in pixels.indices) {
            val e = expected[i].arr()
            for (ch in 0..3) {
                assertEquals(
                    "pixel[$i] channel[$ch]",
                    e[ch].num().toInt(),
                    rgba[i * 4 + ch].toInt() and 0xFF,
                )
            }
        }

        // the wrap-sensitive probe pixel (235, 245, 250) — signed math = 0
        assertEquals(127, rgba[3 * 4 + 3].toInt() and 0xFF)
    }

    @Test
    fun testMainStyleAlphaCounts() {
        val tm = golden()["test_main"]
        val w = tm["width"].num().toInt()
        val h = tm["height"].num().toInt()
        val threshold = tm["threshold"].num().toInt()
        val softness = tm["softness"].num().toInt()

        // white canvas with a black rect x20..99, y20..59 (test_main.py)
        val rgb = ByteArray(w * h * 3) { 0xFF.toByte() }
        for (x in 20 until 100) {
            for (y in 20 until 60) {
                val i = (y * w + x) * 3
                rgb[i] = 0
                rgb[i + 1] = 0
                rgb[i + 2] = 0
            }
        }

        val alpha = Transparency.alphaOf(rgb, w, h, threshold, softness)
        var zero = 0
        var nonzero = 0
        for (a in alpha) {
            if ((a.toInt() and 0xFF) == 0) zero++ else nonzero++
        }
        assertEquals("zero_count", tm["zero_count"].num().toInt(), zero)
        assertEquals("nonzero_count", tm["nonzero_count"].num().toInt(), nonzero)
        assertEquals("corner_alpha", tm["corner_alpha"].num().toInt(), alpha[0].toInt() and 0xFF)
        assertEquals(
            "rect_center_alpha",
            tm["rect_center_alpha"].num().toInt(),
            alpha[40 * w + 60].toInt() and 0xFF,
        )
        assertEquals(
            "just_outside_alpha",
            tm["just_outside_alpha"].num().toInt(),
            alpha[40 * w + 100].toInt() and 0xFF,
        )
    }
}
