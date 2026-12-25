package com.pdfsigner.engine

/**
 * Port of `src/core/layout.py` (`PageLayout`):
 *
 *  - `_parse_text_blocks`: keep raw block bboxes (union of ALL lines,
 *    whitespace-only included), drop whitespace-only lines and blocks that
 *    end up with no lines — this reproduces `page.get_text("dict")` +
 *    Python's `str.strip()` filtering;
 *  - `get_alignment_block`: first block intersecting the placeholder whose
 *    centre or left edge is within [ALIGN_TOLERANCE] of it.
 */
internal class PageLayout(val blocks: List<ParsedBlock>) {

    fun getAlignmentBlock(placeholder: PdfRect): AlignmentBlock {
        for (block in blocks) {
            if (!block.rect.intersects(placeholder)) continue

            val blockLeft = block.visualLefts.min()
            val blockRight = block.visualRights.max()
            val blockCenter = (blockLeft + blockRight) / 2
            val phCenter = (placeholder.x0 + placeholder.x1) / 2

            if (kotlin.math.abs(phCenter - blockCenter) <= ALIGN_TOLERANCE) {
                return AlignmentBlock(Align.CENTER, blockLeft, blockRight, block.rect.y0, block.rect.y1)
            }
            if (kotlin.math.abs(placeholder.x0 - blockLeft) <= ALIGN_TOLERANCE) {
                return AlignmentBlock(Align.LEFT, blockLeft, blockRight, block.rect.y0, block.rect.y1)
            }
        }
        return AlignmentBlock(null, placeholder.x0, placeholder.x1, placeholder.y0, placeholder.y1)
    }

    companion object {
        /** layout.py `PageLayout(page.get_text("dict"))` — parse raw device blocks. */
        fun fromRaw(rawBlocks: List<RawBlock>): PageLayout = PageLayout(parse(rawBlocks))

        fun parse(rawBlocks: List<RawBlock>): List<ParsedBlock> {
            val parsed = mutableListOf<ParsedBlock>()
            for (rawBlock in rawBlocks) {
                val lines = mutableListOf<ParsedLine>()
                for (line in rawBlock.lines) {
                    // Python: "".join(span texts).strip() — Kotlin's trim()
                    // (isWhitespace || isSpaceChar) matches str.isspace()
                    // for every character the fixtures can contain.
                    if (line.text().trim().isEmpty()) continue
                    lines += ParsedLine(line.bbox(), line.chars)
                }
                if (lines.isNotEmpty()) {
                    parsed += ParsedBlock(rawBlock.bbox(), lines)
                }
            }
            return parsed
        }
    }
}
