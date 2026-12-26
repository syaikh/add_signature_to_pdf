package com.pdfsigner.app.sign

import com.pdfsigner.engine.PdfRect
import kotlin.math.roundToInt

/** Normalized display-space rect (0..1 relative to the rendered page bitmap). */
data class NormalizedRect(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val width: Float get() = x1 - x0
    val height: Float get() = y1 - y0
}

/**
 * Pure geometry for the preview overlay, kept Android-free for JVM tests.
 *
 * PDFBox text positions (and therefore the engine preview rects) are already
 * in displayed, top-down page space: `/Rotate 90` and `/Rotate 270` swap the
 * displayed width/height relative to the crop box, while the rects themselves
 * need no rotation. The app normalizes them by the displayed size so the
 * composable can multiply by the rendered bitmap size.
 */
object PreviewGeometry {

    /** Display width × height in points; /Rotate 90 and 270 swap crop-box dims. */
    fun displaySize(pageWidth: Float, pageHeight: Float, rotation: Int): Pair<Float, Float> {
        val r = ((rotation % 360) + 360) % 360
        return if (r == 90 || r == 270) pageHeight to pageWidth else pageWidth to pageHeight
    }

    fun normalize(
        rect: PdfRect,
        pageWidth: Float,
        pageHeight: Float,
        rotation: Int,
    ): NormalizedRect {
        val (w, h) = displaySize(pageWidth, pageHeight, rotation)
        return NormalizedRect(rect.x0 / w, rect.y0 / h, rect.x1 / w, rect.y1 / h)
    }

    /** Render bitmap dimensions matching the display aspect, long edge <= [maxDim]. */
    fun renderSize(
        pageWidth: Float,
        pageHeight: Float,
        rotation: Int,
        maxDim: Int,
    ): Pair<Int, Int> {
        val (w, h) = displaySize(pageWidth, pageHeight, rotation)
        if (w <= 0f || h <= 0f || maxDim <= 0) return 1 to 1
        val aspect = w / h
        return if (aspect >= 1f) {
            maxDim to (maxDim / aspect).roundToInt().coerceAtLeast(1)
        } else {
            (maxDim * aspect).roundToInt().coerceAtLeast(1) to maxDim
        }
    }
}
