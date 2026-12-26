package com.pdfsigner.app.sign

import com.pdfsigner.engine.PdfRect
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure display-space normalization for the preview overlay. */
class PreviewGeometryTest {

    @Test
    fun displaySizeSwapsWidthAndHeightForQuarterTurns() {
        assertEquals(612f to 792f, PreviewGeometry.displaySize(612f, 792f, 0))
        assertEquals(792f to 612f, PreviewGeometry.displaySize(612f, 792f, 90))
        assertEquals(612f to 792f, PreviewGeometry.displaySize(612f, 792f, 180))
        assertEquals(792f to 612f, PreviewGeometry.displaySize(612f, 792f, 270))
        // Out-of-range / negative rotations normalize mod 360.
        assertEquals(792f to 612f, PreviewGeometry.displaySize(612f, 792f, 450))
        assertEquals(792f to 612f, PreviewGeometry.displaySize(612f, 792f, -90))
    }

    @Test
    fun normalizeUsesDisplayDimensions() {
        val rect = PdfRect(72f, 96f, 192f, 156f)
        val r0 = PreviewGeometry.normalize(rect, 612f, 792f, 0)
        assertEquals(72f / 612f, r0.x0, 1e-6f)
        assertEquals(96f / 792f, r0.y0, 1e-6f)
        assertEquals(192f / 612f, r0.x1, 1e-6f)
        assertEquals(156f / 792f, r0.y1, 1e-6f)

        // Rotated display: page is 792 wide × 612 tall.
        val r90 = PreviewGeometry.normalize(rect, 612f, 792f, 90)
        assertEquals(72f / 792f, r90.x0, 1e-6f)
        assertEquals(96f / 612f, r90.y0, 1e-6f)
        assertEquals(192f / 792f, r90.x1, 1e-6f)
        assertEquals(156f / 612f, r90.y1, 1e-6f)
    }

    @Test
    fun normalizeMatchesSimpleFullPageRect() {
        val full = PdfRect(0f, 0f, 612f, 792f)
        val r = PreviewGeometry.normalize(full, 612f, 792f, 0)
        assertEquals(0f, r.x0, 0f)
        assertEquals(0f, r.y0, 0f)
        assertEquals(1f, r.x1, 0f)
        assertEquals(1f, r.y1, 0f)
        assertEquals(1f, r.width, 0f)
        assertEquals(1f, r.height, 0f)
    }

    @Test
    fun renderSizePreservesAspectAndCapsLongEdge() {
        assertEquals(742 to 960, PreviewGeometry.renderSize(612f, 792f, 0, 960))
        assertEquals(960 to 742, PreviewGeometry.renderSize(612f, 792f, 90, 960))

        val (w, h) = PreviewGeometry.renderSize(612f, 792f, 0, 720)
        assertEquals((720 * 612f / 792f).toInt(), w)
        assertEquals(720, h)

        val (landW, landH) = PreviewGeometry.renderSize(800f, 400f, 0, 400)
        assertEquals(400 to 200, landW to landH)
    }

    @Test
    fun renderSizeGuardsDegenerateInput() {
        assertEquals(1 to 1, PreviewGeometry.renderSize(0f, 792f, 0, 960))
        assertEquals(1 to 1, PreviewGeometry.renderSize(612f, 792f, 0, 0))
    }
}
