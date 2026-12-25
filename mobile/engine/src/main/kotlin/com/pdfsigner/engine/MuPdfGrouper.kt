package com.pdfsigner.engine

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Line-for-line port of MuPDF's stext device grouping rule
 * (`fz_add_stext_char_imp`, stext-device.c, MuPDF 1.28.6) — the code path
 * behind PyMuPDF's `get_text("dict")` for TEXTFLAGS_DICT (no boxer: the
 * flags contain neither FZ_STEXT_SEGMENT nor FZ_STEXT_PRESERVE_SPANS, and
 * force_new_line is therefore always 0).
 *
 * Scope of this port (all verified against the fixtures):
 *  - horizontal writing mode, LTR bidi (bidi = 0), unrotated text
 *    (all fixtures are rot=0) — the vertical/RTL branches are omitted;
 *  - FZ_STEXT_COLLECT_STYLES is off → the check_for_fake_bold path is
 *    omitted, but the backward-compatible fake-bold skip stays on;
 *  - lines/blocks are appended in stream order (MuPDF does not sort).
 *
 * All distances are in units of `size` (the text-matrix expansion).
 */
internal object MuPdfGrouper {

    // stext-device.c grouping constants
    private const val PARAGRAPH_DIST = 1.5f
    private const val SPACE_DIST = 0.15f
    private const val SPACE_MAX_DIST = 0.8f
    private const val BASE_MAX_DIST = 0.8f
    private const val FAKE_BOLD_MAX_DIST = 0.1f

    fun group(chars: List<RawChar>): List<RawBlock> {
        val blocks = mutableListOf<RawBlock>()
        var curBlock: RawBlock? = null
        var curLine: RawLine? = null
        var lastLine: RawLine? = null

        // dev->pen (q of last emitted char), dev->lag_pen (p of last emitted
        // char), dev->lastchar, dev->start (p of first char of cur line)
        var penX = 0f; var penY = 0f
        var lagX = 0f; var lagY = 0f
        var lastChar = 0
        var startX = 0f
        var maybeBullet = false

        for (ch in chars) {
            val size = ch.size
            val pX = ch.x
            val pY = ch.y
            // horizontal mode: q = origin + adv * (1, 0)
            val qX = ch.x + ch.w
            val qY = ch.y
            val noGlyph = ch.code == NO_GLYPH
            val isMn = !noGlyph && Character.getType(ch.code) == Character.NON_SPACING_MARK.toInt()

            // No-glyph / marking-nonspacing chars attach to the current line
            // at the pen position without advancing it (stext-device.c:860).
            if (curLine != null && (noGlyph || isMn)) {
                val code = if (noGlyph) NO_GLYPH else ch.code
                curLine.chars += CharBox(
                    if (code == NO_GLYPH) 0xFFFD else code,
                    penX, penY - ch.ascent, penX, penY - ch.descent, size,
                )
                lastChar = code
                lastLine = curLine
                continue
            }

            var newPara = false
            var newLine = true
            var addSpace = 0

            val line = curLine
            if (line == null) {
                newPara = true
            } else {
                // Fake bold: same char printed twice in the same place.
                // (glyph >= 0 holds for every char reaching this point.)
                val dist = hypot(pX - lagX, pY - lagY) / size
                if (dist < FAKE_BOLD_MAX_DIST && ch.code == lastChar) continue

                // Motion since the last character (ndir = (1, 0), rot=0):
                val spacing = (pX - penX) / size
                val baseOffset = (pY - penY) / size

                if (abs(baseOffset) < BASE_MAX_DIST) {
                    // Small enough off-baseline: stay on this line or start a
                    // new one depending on how far the pen moved along it.
                    if (abs(spacing) < SPACE_DIST) {
                        newLine = false
                    } else if (spacing < 0 && spacing > -SPACE_MAX_DIST) {
                        newLine = false // overlapping glyphs — live with it
                    } else if (spacing > 0 && spacing < SPACE_MAX_DIST) {
                        if (mayAddSpace(lastChar)) {
                            addSpace = 1 + (if (spacing > SPACE_DIST * 2) 1 else 0)
                        }
                        newLine = false
                    } else {
                        newLine = true // large jump — probably a table column
                    }
                } else if (abs(baseOffset) <= PARAGRAPH_DIST) {
                    // Enough for a new line, not enough for a new paragraph.
                    // Indent check spots text-indent style paragraphs.
                    if (pX - startX > 0.5f && !maybeBullet) newPara = true
                    newLine = true
                } else {
                    // Way off the baseline — open a new paragraph.
                    newPara = true
                    newLine = true
                }
            }

            if (newPara || curBlock == null) {
                curBlock = RawBlock().also { blocks += it }
                curLine = null
            }

            // Dehyphenate bookkeeping: a line broken right after a hyphen is
            // flagged JOINED (read only by the search-time flatten pass).
            if (newLine && lastLine != null && isUnicodeHyphen(lastChar)) {
                lastLine.joined = true
            }

            if (newLine || curLine == null) {
                curLine = RawLine().also { curBlock!!.lines += it }
                startX = pX
                maybeBullet = plausibleBullet(ch.code)
            }

            // Synthetic space for a small forward gap after a space-capable
            // char: quad spans [previous pen, current origin] with the
            // current font's box (non-accurate mode).
            if (addSpace != 0 && ch.code != ' '.code) {
                curLine.chars += CharBox(
                    ' '.code,
                    penX, penY - ch.ascent, pX, penY - ch.descent, size,
                )
            }
            curLine.chars += CharBox(ch.code, pX, pY - ch.ascent, qX, pY - ch.descent, size)

            lastChar = ch.code
            lastLine = curLine
            lagX = pX; lagY = pY
            penX = qX; penY = qY
        }
        return blocks
    }

    /** `may_add_space` — only basic-latin-ish chars may trigger a synthetic space. */
    private fun mayAddSpace(lastChar: Int): Boolean =
        lastChar != ' '.code && (lastChar < 0x700 || lastChar in 0x2000..0x20CF)

    /** `fz_is_unicode_hyphen`. */
    fun isUnicodeHyphen(c: Int): Boolean =
        c == '-'.code || c == 0xAD || c == 0x2010 || c == 0x2011

    /** `plausible_bullet` — first char of a line that may be a list bullet. */
    private fun plausibleBullet(c: Int): Boolean = when {
        c == '*'.code -> true
        c == 0x00B7 || c == 0x2022 || c == 0x2023 || c == 0x2043 ||
            c == 0x204C || c == 0x204D || c == 0x2219 ||
            c == 0x25C9 || c == 0x25CB || c == 0x25CF || c == 0x25D8 ||
            c == 0x25E6 || c == 0x2619 ||
            c == 0x261A || c == 0x261B || c == 0x261C || c == 0x261D ||
            c == 0x261E || c == 0x261F ||
            c == 0x2765 || c == 0x2767 || c == 0x29BE || c == 0x29BF ||
            c == 0x2660 || c == 0x2661 || c == 0x2662 || c == 0x2663 ||
            c == 0x2664 || c == 0x2665 || c == 0x2666 || c == 0x2667 -> true
        c == 0x1F446 || c == 0x1F447 || c == 0x1F448 || c == 0x1F449 ||
            c == 0x1F597 || c == 0x1F598 || c == 0x1F599 || c == 0x1F59A ||
            c == 0x1F59B || c == 0x1F59C || c == 0x1F59D || c == 0x1F59E ||
            c == 0x1F59F || c == 0x1F5A0 || c == 0x1F5A1 || c == 0x1F5A2 ||
            c == 0x1F5A3 || c == 0x1FBC1 || c == 0x1FBC2 || c == 0x1FBC3 ||
            c == 0xFFFD -> true
        c in '0'.code..'9'.code -> true
        else -> false
    }
}
