package com.pdfsigner.engine

import java.text.Normalizer

/**
 * Port of PyMuPDF `TextPage.search` / `Page.search_for` semantics
 * (`JM_search_stext_page` → MuPDF `fz_search_stext_page`, MuPDF 1.28.6):
 *
 *  1. flatten the grouped page into a haystack string + a position map
 *     (`fz_new_buffer_from_flattened_stext_page`, FZ_TEXT_FLATTEN_ALL —
 *     lines in a block join with a space when needed, paragraphs too,
 *     lines broken after a hyphen join directly with the hyphen dropped);
 *  2. transform haystack and needle with FZ_SEARCH_IGNORE_CASE
 *     (NFKD → fullwidth-fold → hyphen-fold → uppercase → canon whitespace
 *     → squash space runs → NFC on flush);
 *  3. find non-overlapping exact matches left-to-right;
 *  4. gather the matched stext chars' quads, merging adjacent quads
 *     (hfuzz = 0.5·size, vfuzz = 0.1·size along the line);
 *  5. convert to rects and join adjacent same-line overlapping rects
 *     (PyMuPDF's post-processing: equal y1 + strict overlap).
 *
 * Like the Python side this runs on the *search* text page (dehydrated
 * lines flagged JOINED by the grouper), while layout runs on the raw
 * dict output — the two differ only in that flag.
 */
internal object TextSearch {

    private class CharRef(val line: RawLine, val index: Int)

    private class Quad(
        var llX: Float, var llY: Float,
        var ulX: Float, var ulY: Float,
        var lrX: Float, var lrY: Float,
        var urX: Float, var urY: Float,
    ) {
        fun rect() = PdfRect(
            minOf(llX, ulX), minOf(ulY, urY),
            maxOf(lrX, urX), maxOf(llY, urY),
        )
    }

    fun search(blocks: List<RawBlock>, needle: String): List<PdfRect> {
        if (needle.isEmpty()) return emptyList()

        // 1. haystack + position map (one entry per emitted rune)
        val hay = mutableListOf<Int>()
        val map = mutableListOf<CharRef?>()
        flatten(blocks, hay, map)

        // 2. spin both sides into the same search alphabet
        val (spunHay, spunIdx) = transform(hay)
        val spunNeedle = transform(codePointsOf(needle)).first
        if (spunNeedle.isEmpty() || spunHay.size < spunNeedle.size) return emptyList()

        // 3.-4. matches, left to right, resuming after each match end
        val quads = mutableListOf<Quad>()
        var from = 0
        while (true) {
            val begin = indexOf(spunHay, spunNeedle, from) ?: break
            val endIncl = begin + spunNeedle.size - 1
            from = endIncl + 1

            // Skip synthetic chars at the match edges; a match consisting
            // only of synthetic chars is discarded (MuPDF behaviour).
            var b = begin
            var e = endIncl
            while (b < e && map[spunIdx[b]] == null) b++
            while (e > b && map[spunIdx[e]] == null) e--
            if (map[spunIdx[b]] == null || map[spunIdx[e]] == null) continue

            for (spunI in b..e) {
                val ref = map[spunIdx[spunI]] ?: continue
                addQuad(quads, ref.line.chars[ref.index])
            }
        }

        // 5. quad rects, then PyMuPDF's overlapping-rect join on one line
        val rects = quads.map { it.rect() }.toMutableList()
        var i = 0
        while (i < rects.size - 1) {
            val v1 = rects[i]
            val v2 = rects[i + 1]
            if (v1.y1 != v2.y1 || !v1.intersects(v2)) {
                i++
                continue
            }
            rects[i] = PdfRect(
                minOf(v1.x0, v2.x0), minOf(v1.y0, v2.y0),
                maxOf(v1.x1, v2.x1), maxOf(v1.y1, v2.y1),
            )
            rects.removeAt(i + 1)
        }
        return rects
    }

    /**
     * `do_flatten` with FZ_TEXT_FLATTEN_ALL: walk blocks/lines/chars,
     * drop soft hyphens (and the trailing hyphen of JOINED lines), join
     * lines within a block and blocks with a space when the previous text
     * did not already end in whitespace/a hyphen. Synthetic spaces map to
     * a null [CharRef] (they carry no stext char).
     */
    private fun flatten(blocks: List<RawBlock>, hay: MutableList<Int>, map: MutableList<CharRef?>) {
        var ws = false
        for (block in blocks) {
            var joinLine = false
            for (li in block.lines.indices) {
                val line = block.lines[li]
                joinLine = false
                for (ci in line.chars.indices) {
                    val c = line.chars[ci].code
                    if (ci == line.chars.lastIndex) {
                        if (c == 0xAD) { joinLine = true; continue }
                        if (line.joined) { joinLine = true; continue }
                    } else if (c == 0xAD) {
                        continue
                    }
                    hay += c
                    map += CharRef(line, ci)
                    ws = MuPdfGrouper.isUnicodeHyphen(c) || isUnicodeWhitespace(c)
                }
                if (joinLine) continue
                if (li < block.lines.lastIndex) {
                    if (!ws) { hay += ' '.code; map += null }
                    ws = true
                }
            }
            if (joinLine) continue
            if (!ws) { hay += ' '.code; map += null }
            ws = true
        }
    }

    /**
     * FZ_SEARCH_IGNORE_CASE text transform, per input code point:
     * NFKD → fullwidth-fold → hyphen-fold → uppercase → canon → squash
     * space runs; returns spun code points + spun→original index map.
     * The COMPOSE flush is a best-effort NFC (fixtures contain no
     * combining marks, where it would matter).
     */
    private fun transform(cps: List<Int>): Pair<List<Int>, List<Int>> {
        val out = mutableListOf<Int>()
        val idx = mutableListOf<Int>()
        val pending = mutableListOf<Pair<Int, Int>>() // (original index, code point)

        fun flush() {
            if (pending.size > 1) {
                val composed = Normalizer.normalize(
                    pending.joinToString("") { String(Character.toChars(it.second)) },
                    Normalizer.Form.NFC,
                )
                val orig = pending.first().first
                composed.codePoints().forEach { out += it; idx += orig }
            } else {
                for ((orig, cp) in pending) { out += cp; idx += orig }
            }
            pending.clear()
        }

        for ((i, cp0) in cps.withIndex()) {
            // NFKD of a single code point (Unicode decompositions are per-char)
            val decomp = Normalizer.normalize(String(Character.toChars(cp0)), Normalizer.Form.NFKD)
            for (ch in decomp) {
                var c = ch.code
                if (c in 0xFF01..0xFF5E) c = c - 0xFF01 + 0x21
                if (MuPdfGrouper.isUnicodeHyphen(c)) c = '-'.code
                c = Character.toUpperCase(c)
                c = canon(c)
                if (c == ' '.code && pending.isNotEmpty() && pending.last().second == ' '.code) {
                    continue // squash runs of spaces
                }
                if (Character.getType(c) == Character.NON_SPACING_MARK.toInt() && pending.isNotEmpty()) {
                    pending.add(i to c)
                } else {
                    flush()
                    pending.add(i to c)
                }
            }
        }
        flush()
        return out to idx
    }

    private fun canon(c: Int): Int = when {
        c == '\r'.code || c == '\n'.code || c == '\t'.code -> ' '.code
        isUnicodeSpaceEquivalent(c) || c == 0x2028 || c == 0x2029 -> ' '.code
        c in intArrayOf(9, 10, 11, 12, 13, 32) -> ' '.code
        else -> c
    }

    private fun isUnicodeSpaceEquivalent(c: Int): Boolean = when (c) {
        0xA0, 0x1680, 0x202F, 0x205F, 0x3000 -> true
        in 0x2000..0x200A -> true
        else -> false
    }

    private fun isUnicodeWhitespace(c: Int): Boolean =
        isUnicodeSpaceEquivalent(c) || c == 0x2028 || c == 0x2029 ||
            (c in 1..255 && (c == 9 || c == 10 || c == 11 || c == 12 || c == 13 || c == 32))

    private fun indexOf(hay: List<Int>, needle: List<Int>, from: Int): Int? {
        outer@ for (i in from..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return null
    }

    /** Code points of [s] (avoiding IntStream.toList, which some JDKs lack). */
    private fun codePointsOf(s: String): List<Int> {
        val list = mutableListOf<Int>()
        val it = s.codePoints().iterator()
        while (it.hasNext()) list += it.nextInt()
        return list
    }

    /** `add_quad` — merge into the previous quad when the corners are close. */
    private fun addQuad(quads: MutableList<Quad>, cb: CharBox) {
        val llX = cb.x0; val llY = cb.y1
        val ulX = cb.x0; val ulY = cb.y0
        val lrX = cb.x1; val lrY = cb.y1
        val urX = cb.x1; val urY = cb.y0
        val hfuzz = 0.5f * cb.size
        val vfuzz = 0.1f * cb.size
        if (quads.isNotEmpty()) {
            val t = quads.last()
            if (kotlin.math.abs(t.lrX - llX) < hfuzz && kotlin.math.abs(t.lrY - llY) < vfuzz &&
                kotlin.math.abs(t.urX - ulX) < hfuzz && kotlin.math.abs(t.urY - ulY) < vfuzz
            ) {
                t.urX = urX; t.urY = urY
                t.lrX = lrX; t.lrY = lrY
                return
            }
        }
        quads += Quad(llX, llY, ulX, ulY, lrX, lrY, urX, urY)
    }
}
