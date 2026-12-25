package com.pdfsigner.engine

/*
 * Core models — line-for-line ports of the server's src/core/models.py.
 * Every constant here is part of the M2 parity contract (golden JSON).
 */

const val PLACEHOLDER = "{{SIGNATURE}}"
const val LEFT_MARGIN = 15.0f
const val SPACE_HEIGHT_FACTOR = 0.90f
const val SPACE_TOP_MARGIN = 2.0f
const val SPACE_BOTTOM_MARGIN = 2.0f
const val TOP_PADDING = 2.0f
const val ALIGN_TOLERANCE = 8.0f
const val MIN_HEIGHT_FACTOR = 1.0f
const val FALLBACK_IMG_HEIGHT = 60.0f
const val MIN_LINE_WIDTH = 10.0f

/** Axis-aligned rect in top-down page coordinates (PyMuPDF convention). */
data class PdfRect(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val width: Float get() = x1 - x0
    val height: Float get() = y1 - y0
    val isEmpty: Boolean get() = x0 >= x1 || y0 >= y1

    /** Strict positive-area overlap — PyMuPDF `Rect.intersects` semantics. */
    fun intersects(o: PdfRect): Boolean =
        !isEmpty && !o.isEmpty &&
            x0 < o.x1 && o.x0 < x1 &&
            y0 < o.y1 && o.y0 < y1

    fun union(o: PdfRect): PdfRect = PdfRect(
        minOf(x0, o.x0), minOf(y0, o.y0), maxOf(x1, o.x1), maxOf(y1, o.y1),
    )

    companion object {
        /** Neutral element of [union] (MuPDF `fz_empty_rect`). */
        fun empty() = PdfRect(
            Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE,
        )
    }
}

/** Sentinel code for a glyph the font cannot map (MuPDF `glyph == -1`). */
const val NO_GLYPH = -1

/** One glyph as extracted from the content stream (see StreamOrderExtractor). */
data class RawChar(
    val code: Int,      // unicode code point, or NO_GLYPH
    val x: Float,       // pen origin (advance start), page units
    val y: Float,       // baseline, top-down
    val w: Float,       // advance width in page units
    val size: Float,    // font size = text-matrix expansion (thresholds / size)
    val ascent: Float,  // size * FontDescriptor.Ascent/1000   (> 0, above baseline)
    val descent: Float, // size * FontDescriptor.Descent/1000  (< 0, below baseline)
)

/** A glyph box as placed by the grouping pass (top-down page coords). */
data class CharBox(
    val code: Int,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    /** Font size (text-matrix expansion) — search-quad merge fuzz uses it. */
    val size: Float = 0f,
)

/** Device-level line: every glyph in stream order (spaces included). */
class RawLine(val chars: MutableList<CharBox> = mutableListOf()) {
    /**
     * MuPDF `FZ_STEXT_LINE_FLAGS_JOINED`: the line was broken right after a
     * hyphen and is joined with the next line during search flattening
     * (the trailing hyphen is dropped, no space inserted).
     */
    var joined: Boolean = false

    /** Union of glyph boxes (MuPDF `line->bbox`). */
    fun bbox(): PdfRect = chars.fold(PdfRect.empty()) { acc, c ->
        acc.union(PdfRect(c.x0, c.y0, c.x1, c.y1))
    }

    /** Line text as PyMuPDF joins it for `get_text` (one char per code point). */
    fun text(): String = buildString {
        for (c in chars) if (c.code > 0) appendCodePoint(c.code)
    }
}

/** Device-level block: all lines, *including* whitespace-only ones. */
class RawBlock(val lines: MutableList<RawLine> = mutableListOf()) {
    /** Union of line bboxes (MuPDF `block->bbox`) — raw, pre-filtering. */
    fun bbox(): PdfRect = lines.fold(PdfRect.empty()) { acc, l -> acc.union(l.bbox()) }
}

/** layout.py `ParsedLine` — a kept (non-whitespace) line. */
data class ParsedLine(val rect: PdfRect, val chars: List<CharBox>)

/** layout.py `ParsedBlock` — raw block bbox, whitespace-only lines filtered out. */
data class ParsedBlock(val rect: PdfRect, val lines: List<ParsedLine>) {
    val visualLefts: List<Float> get() = lines.map { it.rect.x0 }
    val visualRights: List<Float> get() = lines.map { it.rect.x1 }
}

enum class Align { CENTER, LEFT }

/** layout.py `AlignmentBlock` — field order mirrors the Python dataclass. */
data class AlignmentBlock(
    val align: Align?,
    val blockX0: Float,
    val blockX1: Float,
    val blockY0: Float,
    val blockY1: Float,
) {
    val blockCenter: Float get() = (blockX0 + blockX1) / 2
    val blockWidth: Float get() = blockX1 - blockX0
}

/**
 * Raw-pixel signature image. Decoding stays outside the engine (Bitmap on
 * Android, BufferedImage in JVM tests) because PDFBox's decode paths need
 * javax.imageio.
 *
 * A regular class, not a data class: the ByteArray fields would give
 * identity `equals`, which is misleading for a value type.
 */
class SignatureImage(
    val width: Int,
    val height: Int,
    val rgb: ByteArray,
    val alpha: ByteArray? = null,
) {
    val aspectRatio: Float get() = width.toFloat() / height.toFloat()

    companion object {
        /**
         * Builds a signature from Android-style ARGB pixels: RGB is kept
         * as-is and alpha is computed from the RGB channels (white →
         * transparent), ignoring any source alpha — exactly like the
         * server's `Image.convert("RGBA")` + `make_transparent`. Uses
         * [Transparency] so the fade-zone wrap stays parity-locked.
         */
        fun fromArgbPixels(
            argb: IntArray,
            width: Int,
            height: Int,
            whiteThreshold: Int = 240,
            alphaSoftness: Int = 10,
        ): SignatureImage {
            require(width > 0 && height > 0) { "image must not be empty" }
            require(argb.size == width * height) { "pixel count mismatch" }
            val n = width * height
            val rgb = ByteArray(n * 3)
            for (i in 0 until n) {
                val p = argb[i]
                rgb[i * 3] = (p shr 16).toByte()
                rgb[i * 3 + 1] = (p shr 8).toByte()
                rgb[i * 3 + 2] = p.toByte()
            }
            val alpha = Transparency.alphaOf(rgb, width, height, whiteThreshold, alphaSoftness)
            return SignatureImage(width, height, rgb, alpha)
        }
    }
}
