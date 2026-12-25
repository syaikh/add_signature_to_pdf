package com.pdfsigner.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** `SignatureImage.fromArgbPixels` — the app's Bitmap → engine bridge. */
class SignatureImageTest {

    @Test
    fun rgbChannelsAreExtractedFromArgb() {
        val sig = SignatureImage.fromArgbPixels(
            intArrayOf(0xFF112233.toInt()), width = 1, height = 1,
        )
        assertEquals(1, sig.width)
        assertEquals(1, sig.height)
        assertEquals(1f, sig.aspectRatio, 0f)
        assertArrayEquals(byteArrayOf(0x11, 0x22, 0x33), sig.rgb)
    }

    @Test
    fun whiteBecomesTransparentAndInkStaysOpaque() {
        val sig = SignatureImage.fromArgbPixels(
            intArrayOf(
                0xFFFFFFFF.toInt(), // white → alpha 0
                0xFF000000.toInt(), // black ink → alpha 255
            ),
            width = 2,
            height = 1,
        )
        val alpha = sig.alpha!!
        assertEquals(0, alpha[0].toInt() and 0xFF)
        assertEquals(255, alpha[1].toInt() and 0xFF)
    }

    @Test
    fun fadeZoneMatchesNumpyWrapParity() {
        // (235, 245, 250) at threshold 240 / softness 10 → 127 (see TransparencyTest)
        val sig = SignatureImage.fromArgbPixels(
            intArrayOf(0xFFEBF5FA.toInt()), width = 1, height = 1,
        )
        assertEquals(127, sig.alpha!![0].toInt() and 0xFF)
    }

    @Test
    fun sourceAlphaIsIgnored() {
        // Transparent black ARGB → RGB is black → opaque, matching PIL convert("RGBA")
        val sig = SignatureImage.fromArgbPixels(
            intArrayOf(0x00000000), width = 1, height = 1,
        )
        assertEquals(255, sig.alpha!![0].toInt() and 0xFF)
    }

    @Test(expected = IllegalArgumentException::class)
    fun pixelCountMismatchRejected() {
        SignatureImage.fromArgbPixels(intArrayOf(0xFF000000.toInt()), width = 2, height = 1)
    }
}
