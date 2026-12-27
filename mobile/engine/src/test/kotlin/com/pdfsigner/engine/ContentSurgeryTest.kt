package com.pdfsigner.engine

import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the content-stream parser — the security-critical piece:
 * it runs on untrusted input and must never crash, never corrupt innocent
 * text, and never re-emit a placeholder.
 *
 * The golden parity tests cover realistic streams end-to-end; these cover
 * the malformed/degenerate shapes a crafted PDF can contain. Streams that
 * expect stripping must select the font (`/F1 12 Tf`) — without it the
 * parser fails closed (no font → no decode → bytes untouched).
 */
class ContentSurgeryTest {

    /** Standalone page with F1 → Helvetica (strip only reads resources). */
    private fun page(): PDPage {
        val p = PDPage()
        val res = PDResources()
        res.put(COSName.getPDFName("F1"), PDType1Font(Standard14Fonts.FontName.HELVETICA))
        p.resources = res
        return p
    }

    private fun bytes(content: String) = content.toByteArray(Charsets.ISO_8859_1)

    private fun strip(content: String): String =
        ContentSurgery.strip(page(), bytes(content)).toString(Charsets.ISO_8859_1)

    private fun stripBoth(content: String): Pair<ByteArray, ByteArray> {
        val input = bytes(content)
        return input to ContentSurgery.strip(page(), input)
    }

    // --- well-formed streams ---------------------------------------------

    @Test
    fun literalStringOnlyPlaceholder() {
        assertEquals("/F1 12 Tf () Tj", strip("/F1 12 Tf ({{SIGNATURE}}) Tj"))
    }

    @Test
    fun literalStringPartialPlaceholder() {
        val out = strip("/F1 12 Tf (Hello {{SIGNATURE}}!) Tj")
        assertTrue(out, out.contains("Hello"))
        assertTrue(out, out.contains("!"))
        assertFalse(out, out.contains("{{SIGNATURE}}"))
    }

    @Test
    fun twoPlaceholdersInOneStream() {
        val out = strip("/F1 12 Tf ({{SIGNATURE}}) Tj (x) Tj ({{SIGNATURE}}) Tj")
        assertFalse(out, out.contains("{{SIGNATURE}}"))
        assertTrue(out, out.contains("(x)"))
    }

    @Test
    fun hexStringPlaceholder() {
        val hex = "{{SIGNATURE}}".encodeToByteArray().joinToString("") { "%02X".format(it) }
        assertEquals("/F1 12 Tf <> Tj", strip("/F1 12 Tf <$hex> Tj"))
    }

    @Test
    fun arrayElementPlaceholder() {
        val out = strip("/F1 12 Tf [(Hello) ({{SIGNATURE}})] TJ")
        assertTrue(out, out.contains("(Hello)"))
        assertFalse(out, out.contains("{{SIGNATURE}}"))
    }

    @Test
    fun placeholderSpanningArrayElements() {
        val out = strip("/F1 12 Tf [(Hello {{SIG) (NATURE}} world)] TJ")
        assertFalse(out, out.contains("{{SIGNATURE}}"))
        assertTrue(out, out.contains("Hello"))
        assertTrue(out, out.contains("world"))
    }

    @Test
    fun placeholderSplitAcrossSingleGlyphTjOperators() {
        // Google Docs / Skia emits one BT ... Tf ... Td <glyph> Tj ET block per glyph.
        val glyphs = "{{SIGNATURE}}".map { c -> "<%02X> Tj".format(c.code) }
        val content = "/F1 12 Tf (H) Tj " + glyphs.joinToString(" ") + " (!) Tj"
        val out = strip(content)
        assertFalse(out, out.contains("S"))
        assertFalse(out, out.contains("{"))
        assertTrue(out, out.contains("(H) Tj"))
        assertTrue(out, out.contains("(!) Tj"))
        assertEquals(13, Regex(Regex.escape("<> Tj")).findAll(out).count())
    }

    @Test
    fun placeholderSplitAcrossLiteralTjOperators() {
        val out = strip("/F1 12 Tf (Hi {{SIG) Tj (NATURE}}!) Tj")
        assertFalse(out, out.contains("{{SIGNATURE}}"))
        assertTrue(out, out.contains("(Hi )"))
        assertTrue(out, out.contains("(!)"))
    }

    // --- malformed input must never crash (B3/B4) -------------------------

    @Test
    fun oddLengthHexIsPaddedNotThrown() {
        // 25 hex digits — spec says the missing final digit is 0; the result
        // is "{{SIGNATURE}p", which is not the placeholder → left alone.
        val out = strip("/F1 12 Tf <7B7B5349474E41545552457D7> Tj")
        assertFalse(out, out.contains("{{SIGNATURE}}"))
    }

    @Test
    fun invalidHexCharactersAreDropped() {
        // "ZZ" is dropped → the remaining digits decode to the placeholder.
        assertEquals("/F1 12 Tf <> Tj", strip("/F1 12 Tf <7B7BZZ5349474E41545552457D7D> Tj"))
    }

    @Test
    fun degenerateNestedOpDoesNotOverlap() {
        // `Tj` inside an array that is itself consumed by `TJ`: both paths
        // see the same string token — must not emit overlapping patches.
        val out = strip("/F1 12 Tf [(a{{SIGNATURE}}b) Tj] TJ")
        assertFalse(out, out.contains("{{SIGNATURE}}"))
    }

    // --- fail-closed font handling (B5) -----------------------------------

    @Test
    fun missingFontResourceSkipsSurgery() {
        val (input, output) = stripBoth("/F9 12 Tf ({{SIGNATURE}}) Tj") // F9 not in resources
        assertSame("no font → no decode → bytes untouched", input, output)
    }

    @Test
    fun malformedTfDoesNotReuseStaleFont() {
        // Second Tf has no font name: must fall back to null, not keep F1 —
        // decoding with the wrong font can cut innocent bytes.
        val (input, output) = stripBoth("/F1 12 Tf (Hello) Tj 12 Tf ({{SIGNATURE}}) Tj")
        assertSame(input, output)
    }

    // --- byte-offset correctness (B2) --------------------------------------

    @Test
    fun unmappedCodeKeepsBytesAndStripsPlaceholder() {
        // 0x01 has no Unicode mapping (Helvetica .notdef): char indexes then
        // differ from byte offsets — cuts must land on code boundaries, the
        // unmapped byte stays, and no stray placeholder bytes survive.
        val out = strip("/F1 12 Tf (A\u0001{{SIGNATURE}}) Tj")
        assertFalse(out, out.contains("{{SIGNATURE}}"))
        assertFalse("no stray closing brace", out.contains("}"))
        assertTrue(out, out.contains("A"))
    }

    // --- quote operators preserve line/word/char spacing (B1) -------------

    @Test
    fun singleQuoteOperatorPreservesLineMove() {
        val out = strip("/F1 12 Tf (Hello {{SIGNATURE}}) '")
        assertFalse(out, out.contains("{{SIGNATURE}}"))
        assertTrue(out, out.contains("T* ["))
        assertTrue(out, out.endsWith("] TJ"))
        assertFalse(out, out.contains("'"))
    }

    @Test
    fun doubleQuoteOperatorPreservesSpacingOperands() {
        val out = strip("/F1 12 Tf 2 1 (Hello {{SIGNATURE}}) \"")
        assertFalse(out, out.contains("{{SIGNATURE}}"))
        assertTrue(out, out.contains("2 Tw 1 Tc T* ["))
        assertFalse(out, out.contains("\""))
    }

    @Test
    fun emptyQuotePlaceholderKeepsOperatorsAndOperands() {
        assertEquals("/F1 12 Tf () '", strip("/F1 12 Tf ({{SIGNATURE}}) '"))
        assertEquals(
            "/F1 12 Tf 2 1 () \"",
            strip("/F1 12 Tf 2 1 ({{SIGNATURE}}) \""),
        )
    }

    // --- re-encoding / tokenizer edges (B9) -------------------------------

    @Test
    fun literalReencodeEscapesRawLineBreaksAndControls() {
        val out = strip("/F1 12 Tf (a\nb{{SIGNATURE}}\u0001) Tj")
        assertFalse(out, out.contains("{{SIGNATURE}}"))
        assertTrue(out, out.contains("\\n"))
        assertTrue(out, out.contains("\\001"))
        assertFalse("raw newline must not remain in literal", out.contains("\n"))
    }

    @Test
    fun inlineImageFalseEiInsideBinaryDataDoesNotCorruptData() {
        // The binary image data contains a fake " EI " followed by a fake
        // text-showing operator; the real terminator is the later " EI Q".
        val content = "/F1 12 Tf ({{SIGNATURE}}) Tj q BI /W 1 /H 1 /BPC 8 /CS /G " +
            "ID \u0000 EI ({{SIGNATURE}}) Tj \u0001 EI Q"
        val out = strip(content)
        // Original text placeholder stripped, binary copy preserved untouched.
        assertEquals(1, Regex(Regex.escape("{{SIGNATURE}}")).findAll(out).count())
        assertTrue(out, out.contains("({{SIGNATURE}}) Tj \u0001 EI Q"))
    }

    // --- contract ----------------------------------------------------------

    @Test
    fun untouchedContentReturnedAsIs() {
        val (input, output) = stripBoth("(Hello World) Tj")
        assertSame(input, output)
    }
}
