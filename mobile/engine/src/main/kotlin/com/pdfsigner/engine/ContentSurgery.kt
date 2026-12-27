package com.pdfsigner.engine

import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import java.io.ByteArrayOutputStream

/**
 * Removes `{{SIGNATURE}}` placeholders from a page's content streams.
 *
 * The server implementation uses PyMuPDF's redaction API, which PDFBox does
 * not provide in any version. Instead we perform content-stream surgery:
 * tokenize the (decompressed) stream, track the active font via `Tf`, decode
 * text-showing operands (`Tj`, `TJ`, `'`, `"`) with [PDFont.toUnicode], and
 * byte-patch out the placeholder glyphs — preserving every other byte of the
 * original stream.
 *
 * The caller paints a white rectangle over the same region afterwards
 * (mirroring PyMuPDF's `fill=(1,1,1)` redaction fill) and verifies by
 * re-extracting text.
 */
internal object ContentSurgery {

    // PLACEHOLDER comes from the package-level constant in Models.kt — a
    // second copy here could drift from the search side (TextSearch).

    private sealed class Tok {
        abstract val start: Int
        abstract val end: Int

        /** A decoded string operand (literal `(...)` or hex `<...>`). */
        data class Str(
            override val start: Int,
            override val end: Int,
            val bytes: ByteArray,
            val isHex: Boolean,
        ) : Tok()

        /** `[` … `]` group; [elements] are indexes into the token list. */
        data class Arr(
            override val start: Int,
            override val end: Int,
            val elements: List<Int>,
        ) : Tok()

        /** Any other operand: name, number, dict marker, bool, … */
        data class Other(override val start: Int, override val end: Int) : Tok()

        data class Op(
            override val start: Int,
            override val end: Int,
            val name: String,
        ) : Tok()
    }

    private class Replacement(val start: Int, val end: Int, val bytes: ByteArray)

    /**
     * Strips every occurrence of [PLACEHOLDER] from [content] (page [PDPage]
     * provides the font resources). Returns patched bytes — identical to the
     * input when nothing was found.
     *
     * Placeholders can be split across multiple text-showing operators, not
     * just across strings inside one `TJ` array: Google Docs' Skia renderer,
     * for example, emits one `BT ... Tf ... Td <glyph> Tj ET` block per glyph.
     * All text-showing operations are therefore decoded into one logical text
     * stream and matches are mapped back to byte spans in the owning string
     * tokens.
     */
    fun strip(page: PDPage, content: ByteArray): ByteArray {
        val closeToArr = HashMap<Int, Int>() // `]` token index → `[` (Arr) token index
        val tokens = tokenize(content, closeToArr)
        val resources = page.resources
        var currentFont: PDFont? = null
        val shows = mutableListOf<Show>()
        val claimed = HashSet<Int>() // Str token indexes owned by one show op

        for ((i, tok) in tokens.withIndex()) {
            if (tok !is Tok.Op) continue
            when (tok.name) {
                "Tf" -> {
                    // Operands: `/F3 11.04 Tf` → find the last name token.
                    // Any miss leaves the font null — never keep a stale one:
                    // decoding with the wrong font can mis-cut innocent text.
                    currentFont = null
                    for (j in i - 1 downTo maxOf(0, i - 4)) {
                        val t = tokens.getOrNull(j) ?: break
                        if (t is Tok.Other && content[t.start] == '/'.code.toByte()) {
                            val name = String(content, t.start + 1, t.end - t.start - 1, Charsets.US_ASCII)
                            currentFont = try {
                                resources?.getFont(COSName.getPDFName(name))
                            } catch (e: java.io.IOException) {
                                null
                            }
                            break
                        }
                        if (t !is Tok.Other) break
                    }
                }
                "Tj", "'", "\"" -> {
                    val strIdx = i - 1
                    val strTok = tokens.getOrNull(strIdx) as? Tok.Str ?: continue
                    if (!claimed.add(strIdx)) continue
                    shows += Show(i, tok, strIdx, listOf(strIdx to strTok), currentFont)
                }
                "TJ" -> {
                    // The Arr token sits at the `[` position; the token right
                    // before TJ is the standalone `]`. Resolve via closeToArr.
                    val prev = tokens.getOrNull(i - 1)
                    val arrIdx = when {
                        prev is Tok.Arr -> i - 1
                        prev is Tok.Other && content[prev.start] == ']'.code.toByte() ->
                            closeToArr[i - 1] ?: -1
                        else -> -1
                    }
                    val arrTok = tokens.getOrNull(arrIdx) as? Tok.Arr ?: continue
                    val elems = mutableListOf<Pair<Int, Tok.Str>>()
                    for (e in arrTok.elements) {
                        val t = tokens.getOrNull(e) as? Tok.Str ?: continue
                        if (claimed.add(e)) elems += e to t
                    }
                    if (elems.isNotEmpty()) {
                        shows += Show(i, tok, -1, elems, currentFont)
                    }
                }
            }
        }

        val decodedParts = mutableListOf<DecodedPart>()
        val text = StringBuilder()
        for (show in shows) {
            for ((tokIdx, tok) in show.tokens) {
                val d = decode(tok.bytes, show.font)
                decodedParts += DecodedPart(tokIdx, d, text.length, text.length + d.text.length)
                text.append(d.text)
            }
        }
        if (text.length < PLACEHOLDER.length) return content

        /** Byte intervals [start, end) to delete per Str token index. */
        val removed = HashMap<Int, MutableList<IntArray>>()
        var searchFrom = 0
        while (true) {
            val phStart = text.indexOf(PLACEHOLDER, searchFrom)
            if (phStart < 0) break
            val phEnd = phStart + PLACEHOLDER.length
            for (part in decodedParts) {
                if (part.globalEnd <= phStart) continue
                if (part.globalStart >= phEnd) break
                val localStart = maxOf(phStart, part.globalStart) - part.globalStart
                val localEnd = minOf(phEnd, part.globalEnd) - part.globalStart
                val intervals = removed.getOrPut(part.tokIdx) { mutableListOf() }
                for (k in localStart until localEnd) {
                    intervals += intArrayOf(part.decoded.charStart[k], part.decoded.charEnd[k])
                }
            }
            searchFrom = phEnd
        }
        if (removed.isEmpty()) return content

        val replacements = mutableListOf<Replacement>()
        for (show in shows) {
            if (show.tokens.none { it.first in removed }) continue
            val op = tokens[show.opIdx] as Tok.Op
            if (op.name == "TJ") {
                // Array elements are independent string tokens: replace each
                // affected token with its remaining pieces (multiple adjacent
                // strings in a TJ array are valid and visually contiguous).
                for ((tokIdx, tok) in show.tokens) {
                    val intervals = removed[tokIdx] ?: continue
                    val chunks = remainingChunks(tok.bytes, intervals)
                    val repl = if (chunks.isEmpty()) {
                        emptyString(tok.isHex)
                    } else {
                        concat(chunks.map { strOf(it, tok.isHex) })
                    }
                    replacements += Replacement(tok.start, tok.end, repl)
                }
                continue
            }

            val (tokIdx, tok) = show.tokens.first()
            val intervals = removed[tokIdx] ?: continue
            val chunks = remainingChunks(tok.bytes, intervals)
            if (chunks.isEmpty()) {
                // Leave the operator (and any `"` operands) in place: `() Tj`,
                // `() '` and `() "` all keep their line-move/word-spacing effects.
                replacements += Replacement(tok.start, tok.end, emptyString(tok.isHex))
                continue
            }

            // Partial removal in a single-string op: convert `str Tj` to
            // `[before after] TJ`; `'` and `"` additionally preserve their
            // line-move / spacing semantics (see B1).
            val tj = byteArrayOf('['.code.toByte()) +
                concat(chunks.map { strOf(it, tok.isHex) }) +
                "] TJ".toByteArray(Charsets.US_ASCII)
            when (op.name) {
                "'" -> {
                    val repl = "T* ".toByteArray(Charsets.US_ASCII) + tj
                    replacements += Replacement(tok.start, op.end, repl)
                }
                "\"" -> {
                    // Operands precede the string: `aw ac str "` →
                    // `aw Tw ac Tc T* [before after] TJ`.
                    val awTok = tokens.getOrNull(show.strIdx - 2) as? Tok.Other
                    val acTok = tokens.getOrNull(show.strIdx - 1) as? Tok.Other
                    if (awTok != null && acTok != null) {
                        val aw = content.copyOfRange(awTok.start, awTok.end)
                        val ac = content.copyOfRange(acTok.start, acTok.end)
                        val repl = aw +
                            " Tw ".toByteArray(Charsets.US_ASCII) + ac +
                            " Tc T* ".toByteArray(Charsets.US_ASCII) + tj
                        replacements += Replacement(awTok.start, op.end, repl)
                    } else {
                        val repl = "T* ".toByteArray(Charsets.US_ASCII) + tj
                        replacements += Replacement(tok.start, op.end, repl)
                    }
                }
                else -> replacements += Replacement(tok.start, op.end, tj)
            }
        }

        if (replacements.isEmpty()) return content
        val out = ByteArrayOutputStream(content.size)
        var pos = 0
        for (r in replacements.sortedBy { it.start }) {
            check(r.start >= pos) { "overlapping content replacements" }
            out.write(content, pos, r.start - pos)
            out.write(r.bytes)
            pos = r.end
        }
        out.write(content, pos, content.size - pos)
        return out.toByteArray()
    }

    private class Show(
        val opIdx: Int,
        val op: Tok.Op,
        val strIdx: Int,
        val tokens: List<Pair<Int, Tok.Str>>,
        val font: PDFont?,
    )

    private class DecodedPart(
        val tokIdx: Int,
        val decoded: Decoded,
        val globalStart: Int,
        val globalEnd: Int,
    )

    /** Byte chunks of [bytes] left after deleting sorted/merged [intervals]. */
    private fun remainingChunks(bytes: ByteArray, intervals: List<IntArray>): List<ByteArray> {
        if (intervals.isEmpty()) return listOf(bytes)
        val chunks = mutableListOf<ByteArray>()
        var pos = 0
        for (iv in intervals.sortedBy { it[0] }) {
            val start = iv[0].coerceIn(0, bytes.size)
            val end = iv[1].coerceIn(start, bytes.size)
            if (start > pos) chunks += bytes.copyOfRange(pos, start)
            if (end > pos) pos = end
        }
        if (pos < bytes.size) chunks += bytes.copyOfRange(pos, bytes.size)
        return chunks
    }

    private fun concat(parts: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream(parts.sumOf { it.size })
        for (p in parts) out.write(p)
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- decode

    private fun codeWidth(font: PDFont?): Int = if (font is PDType0Font) 2 else 1

    /**
     * Decoded text plus the source-byte span of each character. One code can
     * map to several characters (ligatures) or none (unmapped), so char
     * indexes and byte offsets differ — cuts must land on code boundaries.
     */
    private class Decoded(val text: String, val charStart: IntArray, val charEnd: IntArray)

    private fun decode(bytes: ByteArray, font: PDFont?): Decoded {
        if (font == null) return Decoded("", IntArray(0), IntArray(0))
        val step = codeWidth(font)
        val sb = StringBuilder(bytes.size / step)
        val starts = mutableListOf<Int>()
        val ends = mutableListOf<Int>()
        var i = 0
        while (i + step <= bytes.size) {
            val code = if (step == 2) {
                ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            } else {
                bytes[i].toInt() and 0xFF
            }
            val mapped = font.toUnicode(code)
            if (mapped != null && mapped.isNotEmpty()) {
                for (k in mapped.indices) {
                    starts += i
                    ends += i + step
                }
                sb.append(mapped)
            }
            i += step
        }
        return Decoded(sb.toString(), starts.toIntArray(), ends.toIntArray())
    }

    private fun emptyString(isHex: Boolean) =
        if (isHex) "<>".toByteArray(Charsets.US_ASCII) else "()".toByteArray(Charsets.US_ASCII)

    /** Encodes bytes back to a PDF string token (hex or literal). */
    private fun strOf(bytes: ByteArray, isHex: Boolean): ByteArray {
        if (isHex) {
            val sb = StringBuilder(bytes.size * 2 + 2).append('<')
            for (b in bytes) sb.append(String.format("%02X", b))
            return sb.append('>').toString().toByteArray(Charsets.US_ASCII)
        }
        val out = ByteArrayOutputStream(bytes.size + 2)
        out.write('('.code.toByte().toInt())
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            when (v) {
                '('.code -> out.write("\\(".toByteArray(Charsets.US_ASCII))
                ')'.code -> out.write("\\)".toByteArray(Charsets.US_ASCII))
                '\\'.code -> out.write("\\\\".toByteArray(Charsets.US_ASCII))
                '\r'.code -> out.write("\\r".toByteArray(Charsets.US_ASCII))
                '\n'.code -> out.write("\\n".toByteArray(Charsets.US_ASCII))
                in 0..31, 127 -> {
                    out.write('\\'.code)
                    out.write('0'.code + ((v shr 6) and 7))
                    out.write('0'.code + ((v shr 3) and 7))
                    out.write('0'.code + (v and 7))
                }
                else -> out.write(v)
            }
        }
        out.write(')'.code.toByte().toInt())
        return out.toByteArray()
    }

    // ------------------------------------------------------------- tokenizer

    private fun tokenize(content: ByteArray, closeToArr: MutableMap<Int, Int>): List<Tok> {
        val toks = mutableListOf<Tok>()
        var i = 0
        val n = content.size
        val stack = ArrayDeque<Int>() // indexes of pending `[` tokens

        while (i < n) {
            val b = content[i]
            when {
                b == '%'.code.toByte() -> {
                    while (i < n && content[i] != '\n'.code.toByte() && content[i] != '\r'.code.toByte()) i++
                }
                b == '('.code.toByte() -> {
                    val start = i
                    i = skipLiteralString(content, i)
                    toks += Tok.Str(start, i, decodeLiteralString(content, start, i), isHex = false)
                }
                b == '<'.code.toByte() -> {
                    if (i + 1 < n && content[i + 1] == '<'.code.toByte()) {
                        toks += Tok.Other(i, i + 2); i += 2
                    } else {
                        val start = i
                        var j = i + 1
                        while (j < n && content[j] != '>'.code.toByte()) j++
                        // Spec: whitespace is ignored, a missing final digit
                        // means 0. Stray characters are dropped too — parsing
                        // must never throw on malformed input (B3).
                        val hex = String(content, start + 1, maxOf(0, j - start - 1), Charsets.US_ASCII)
                            .filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
                        val bytes = if (hex.isEmpty()) {
                            ByteArray(0)
                        } else {
                            val padded = if (hex.length % 2 == 1) hex + "0" else hex
                            padded.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                        }
                        toks += Tok.Str(start, minOf(j + 1, n), bytes, isHex = true)
                        i = j + 1
                    }
                }
                b == '>'.code.toByte() -> {
                    if (i + 1 < n && content[i + 1] == '>'.code.toByte()) {
                        toks += Tok.Other(i, i + 2); i += 2
                    } else {
                        toks += Tok.Other(i, i + 1); i++
                    }
                }
                b == '['.code.toByte() -> {
                    stack.addLast(toks.size)
                    toks += Tok.Other(i, i + 1)
                    i++
                }
                b == ']'.code.toByte() -> {
                    val openIdx = stack.removeLastOrNull()
                    val closePos = toks.size
                    toks += Tok.Other(i, i + 1)
                    if (openIdx != null) {
                        val openTok = toks[openIdx]
                        val elements = ((openIdx + 1) until closePos).toList()
                        toks[openIdx] = Tok.Arr(openTok.start, i + 1, elements)
                        closeToArr[closePos] = openIdx
                    }
                    i++
                }
                b == '/'.code.toByte() -> {
                    val start = i
                    i++
                    while (i < n && !isDelimiter(content[i]) && !isWhitespace(content[i])) i++
                    toks += Tok.Other(start, i)
                }
                isWhitespace(b) -> i++
                isDelimiter(b) -> { toks += Tok.Other(i, i + 1); i++ }
                else -> {
                    val start = i
                    while (i < n && !isDelimiter(content[i]) && !isWhitespace(content[i])) i++
                    val word = String(content, start, i - start, Charsets.US_ASCII)
                    if (isOperator(word)) {
                        toks += Tok.Op(start, i, word)
                        if (word == "ID") i = skipInlineImage(content, i)
                    } else {
                        toks += Tok.Other(start, i)
                    }
                }
            }
        }
        return toks
    }

    private fun isWhitespace(b: Byte) =
        b == ' '.code.toByte() || b == '\t'.code.toByte() || b == '\n'.code.toByte() ||
            b == '\r'.code.toByte() || b == 0x0c.toByte()

    private fun isDelimiter(b: Byte) = when (b.toInt().toChar()) {
        '(', ')', '<', '>', '[', ']', '{', '}', '/', '%' -> true
        else -> false
    }

    private fun isOperatorChar(b: Byte): Boolean {
        val c = b.toInt().toChar()
        return c in 'a'..'z' || c in 'A'..'Z' || c == '*' || c == '\'' || c == '"'
    }

    private fun isOperator(word: String) = word.isNotEmpty() && word.all { c ->
        c in 'a'..'z' || c in 'A'..'Z' || c == '*' || c == '\'' || c == '"'
    }

    /** [start] points at `(`; returns index just past the matching `)`. */
    private fun skipLiteralString(content: ByteArray, start: Int): Int {
        var i = start + 1
        var depth = 1
        val n = content.size
        while (i < n) {
            when (content[i].toInt().toChar()) {
                '\\' -> i += 2
                '(' -> { depth++; i++ }
                ')' -> { depth--; i++; if (depth == 0) return i }
                else -> i++
            }
        }
        return n
    }

    private fun decodeLiteralString(content: ByteArray, start: Int, end: Int): ByteArray {
        val out = ByteArrayOutputStream(end - start)
        var i = start + 1
        val last = end - 1 // exclusive of ')'
        while (i < last) {
            val c = content[i]
            if (c == '\\'.code.toByte()) {
                i++
                if (i >= last) break
                when (val e = content[i].toInt().toChar()) {
                    'n' -> { out.write('\n'.code); i++ }
                    'r' -> { out.write('\r'.code); i++ }
                    't' -> { out.write('\t'.code); i++ }
                    'b' -> { out.write(0x08); i++ }
                    'f' -> { out.write(0x0c); i++ }
                    '(' -> { out.write('('.code); i++ }
                    ')' -> { out.write(')'.code); i++ }
                    '\\' -> { out.write('\\'.code); i++ }
                    '\n', '\r' -> {
                        i++
                        if (i < last && content[i] == '\r'.code.toByte()) i++
                        if (i < last && content[i] == '\n'.code.toByte()) i++
                    }
                    in '0'..'7' -> {
                        var v = 0
                        var k = 0
                        while (k < 3 && i < last && content[i] in '0'.code.toByte()..'7'.code.toByte()) {
                            v = (v shl 3) + (content[i] - '0'.code.toByte())
                            i++; k++
                        }
                        out.write(v)
                    }
                    else -> { out.write(content[i].toInt()); i++ }
                }
            } else {
                out.write(c.toInt()); i++
            }
        }
        return out.toByteArray()
    }

    /** [i] is just past `ID`; returns index after the terminating `EI`. */
    private fun skipInlineImage(content: ByteArray, i0: Int): Int {
        var i = i0
        val n = content.size
        while (i < n) {
            if (content[i].toInt().toChar() == 'E' && i + 1 < n && content[i + 1].toInt().toChar() == 'I') {
                val beforeOk = i == 0 || isWhitespace(content[i - 1]) || content[i - 1] == '>'.code.toByte()
                if (beforeOk && looksLikeTokenAfter(content, i + 2)) return i + 2
            }
            i++
        }
        return n
    }

    /**
     * Heuristic guard against the common `" EI "` false positive in binary
     * inline-image data: after `EI` (and optional whitespace) the next token
     * must be the end, a delimiter, or a valid operator word.
     */
    private fun looksLikeTokenAfter(content: ByteArray, from: Int): Boolean {
        var j = from
        val n = content.size
        while (j < n && isWhitespace(content[j])) j++
        if (j >= n) return true
        val b = content[j]
        // After an inline image the next token is normally an operator word
        // or a name operand (`/X`); strings/arrays/dicts starting right after
        // binary data are far more likely to be a false `EI` inside the data.
        if (b == '/'.code.toByte()) return true
        if (!isOperatorChar(b)) return false
        var k = j
        while (k < n && !isWhitespace(content[k]) && !isDelimiter(content[k])) {
            if (!isOperatorChar(content[k])) return false
            k++
        }
        return true
    }
}
