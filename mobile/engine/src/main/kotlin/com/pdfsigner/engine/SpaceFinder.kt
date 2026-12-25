package com.pdfsigner.engine

/**
 * Port of `src/pdf/space_finder.py` — the four rect lookups around a
 * placeholder. Rects arrive in layout order (block order, line order);
 * Python's stable sorts are mirrored by Kotlin's stable min/max.
 */
internal object SpaceFinder {

    fun findSpaceAbovePlaceholder(placeholder: PdfRect, allTextRects: List<PdfRect>): PdfRect? {
        val above = allTextRects.filter {
            it.y1 <= placeholder.y0 && it.width >= MIN_LINE_WIDTH
        }
        if (above.isEmpty()) return null

        val closest = above.maxByOrNull { it.y1 }!! // stable: first max wins
        val spaceY0 = closest.y1
        val spaceY1 = placeholder.y0
        if (spaceY1 - spaceY0 > 0) {
            return PdfRect(placeholder.x0, spaceY0, placeholder.x1, spaceY1)
        }
        return null
    }

    fun findSpaceBelowPlaceholder(placeholder: PdfRect, allTextRects: List<PdfRect>): PdfRect? {
        val below = allTextRects.filter {
            it.y0 >= placeholder.y1 && it.width >= MIN_LINE_WIDTH
        }
        if (below.isEmpty()) return null

        val closest = below.minByOrNull { it.y0 }!! // stable: first min wins
        val spaceY0 = placeholder.y1
        val spaceY1 = closest.y0
        if (spaceY1 - spaceY0 > 0) {
            return PdfRect(placeholder.x0, spaceY0, placeholder.x1, spaceY1)
        }
        return null
    }

    fun findNearestRectBelow(placeholder: PdfRect, nameRects: List<PdfRect>): PdfRect? {
        var best: PdfRect? = null
        var bestDist = Float.MAX_VALUE
        for (r in nameRects) {
            if (r.y0 > placeholder.y0 && r.width >= MIN_LINE_WIDTH) {
                val dist = r.y0 - placeholder.y0
                if (dist < bestDist) {
                    bestDist = dist
                    best = r
                }
            }
        }
        return best
    }

    fun findNearestRectAbove(placeholder: PdfRect, allTextRects: List<PdfRect>): PdfRect? {
        var best: PdfRect? = null
        var bestDist = Float.MAX_VALUE
        for (r in allTextRects) {
            if (r.y1 < placeholder.y0 && r.width >= MIN_LINE_WIDTH) {
                val dist = placeholder.y0 - r.y1
                if (dist < bestDist) {
                    bestDist = dist
                    best = r
                }
            }
        }
        return best
    }
}
