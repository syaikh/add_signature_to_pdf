package com.pdfsigner.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic edge-path tests for the MuPDF grouping rule — the fixtures do
 * not exercise indent/paragraph/fake-bold/bullet/no-glyph shapes, so those
 * branches are covered here with hand-built glyph streams.
 */
class MuPdfGrouperTest {

    private fun ch(code: Int, x: Float, y: Float, w: Float = 5f, size: Float = 10f) =
        RawChar(code, x, y, w, size, ascent = size * 0.75f, descent = -size * 0.25f)

    @Test
    fun sameLineOnSmallAdvance() {
        val blocks = MuPdfGrouper.group(listOf(
            ch('a'.code, 0f, 100f),
            ch('b'.code, 5f, 100f),
        ))
        assertEquals(1, blocks.size)
        assertEquals(1, blocks[0].lines.size)
        assertEquals("ab", blocks[0].lines[0].text())
    }

    @Test
    fun largeForwardJumpStartsNewLine() {
        val blocks = MuPdfGrouper.group(listOf(
            ch('a'.code, 0f, 100f),
            ch('b'.code, 200f, 100f), // spacing ≫ 0.8·size → table column
        ))
        assertEquals(1, blocks.size)
        assertEquals(2, blocks[0].lines.size)
        assertEquals("a", blocks[0].lines[0].text())
        assertEquals("b", blocks[0].lines[1].text())
    }

    @Test
    fun baselineDropOpensNewParagraph() {
        val blocks = MuPdfGrouper.group(listOf(
            ch('a'.code, 0f, 100f),
            ch('b'.code, 0f, 116f), // 1.6·size below baseline > 1.5
        ))
        assertEquals(2, blocks.size)
    }

    @Test
    fun indentOpensParagraphButAlignedDoesNot() {
        val aligned = MuPdfGrouper.group(listOf(
            ch('a'.code, 0f, 100f),
            ch('b'.code, 0.3f, 113f), // baseline step, no indent → same block
        ))
        assertEquals(1, aligned.size)
        assertEquals(2, aligned[0].lines.size)

        val indented = MuPdfGrouper.group(listOf(
            ch('a'.code, 0f, 100f),
            ch('b'.code, 10f, 113f), // indent > 0.5 → new paragraph
        ))
        assertEquals(2, indented.size)
    }

    @Test
    fun bulletSuppressesParagraphBreak() {
        // Line starts with a bullet → the indent check is skipped, so an
        // indented continuation stays in the same block.
        val blocks = MuPdfGrouper.group(listOf(
            ch(0x2022, 0f, 100f),
            ch('b'.code, 10f, 113f),
        ))
        assertEquals(1, blocks.size)
        assertEquals(2, blocks[0].lines.size)
    }

    @Test
    fun fakeBoldDuplicateDropped() {
        val blocks = MuPdfGrouper.group(listOf(
            ch('a'.code, 0f, 100f),
            ch('a'.code, 0.3f, 100f), // same char, same place → dropped
        ))
        assertEquals(1, blocks.size)
        assertEquals(1, blocks[0].lines.size)
        assertEquals(1, blocks[0].lines[0].chars.size)
    }

    @Test
    fun syntheticSpaceInsertedOnSmallGap() {
        val blocks = MuPdfGrouper.group(listOf(
            ch('a'.code, 0f, 100f, w = 5f),
            ch('b'.code, 8f, 100f), // 0.3·size gap → one synthetic space
        ))
        val line = blocks[0].lines[0]
        assertEquals(3, line.chars.size)
        assertEquals(' '.code, line.chars[1].code)
        assertEquals("a b", line.text())
    }

    @Test
    fun hyphenEndingLineFlagsJoined() {
        val blocks = MuPdfGrouper.group(listOf(
            ch('a'.code, 0f, 100f),
            ch('-'.code, 5f, 100f),
            ch('b'.code, 0f, 113f),
        ))
        assertEquals(1, blocks.size)
        assertEquals(2, blocks[0].lines.size)
        assertTrue("line after hyphen is joined", blocks[0].lines[0].joined)
        assertFalse(blocks[0].lines[1].joined)
    }

    @Test
    fun noGlyphAttachesAtPenWithoutAdvancing() {
        val blocks = MuPdfGrouper.group(listOf(
            ch('a'.code, 0f, 100f, w = 5f),
            ch(NO_GLYPH, 999f, 999f), // attaches at the pen, zero width
        ))
        val chars = blocks[0].lines[0].chars
        assertEquals(2, chars.size)
        val g = chars[1]
        assertEquals(0xFFFD, g.code)
        assertEquals(5f, g.x0, 0f)
        assertEquals(5f, g.x1, 0f)
    }
}
