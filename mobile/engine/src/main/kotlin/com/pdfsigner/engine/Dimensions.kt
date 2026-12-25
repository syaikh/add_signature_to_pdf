package com.pdfsigner.engine

/**
 * Port of `src/core/dimensions.py` (`compute_img_dimensions`).
 * Returns (imgWidth, imgHeight).
 */
internal object Dimensions {

    fun computeImgDimensions(
        placeholder: PdfRect,
        spaceRect: PdfRect?,
        aspectRatio: Float,
        upperBoundary: Float?,
        lowerBoundary: Float?,
    ): Pair<Float, Float> {
        var imgHeight = FALLBACK_IMG_HEIGHT

        if (spaceRect != null) {
            val spaceHeight = spaceRect.y1 - spaceRect.y0
            if (spaceRect.y0 < placeholder.y0) {
                val usableHeight =
                    spaceHeight * SPACE_HEIGHT_FACTOR - SPACE_TOP_MARGIN - SPACE_BOTTOM_MARGIN
                if (usableHeight > 0) imgHeight = usableHeight
            } else {
                val totalHeight = spaceHeight + placeholder.height
                val usableHeight =
                    totalHeight * SPACE_HEIGHT_FACTOR - SPACE_TOP_MARGIN - SPACE_BOTTOM_MARGIN
                if (usableHeight > 0) imgHeight = usableHeight
            }
        }

        if (upperBoundary != null && lowerBoundary != null) {
            val totalSpace = lowerBoundary - upperBoundary
            if (totalSpace > 10) imgHeight = totalSpace - 10
        }

        val minH = placeholder.height * MIN_HEIGHT_FACTOR
        if (imgHeight < minH) imgHeight = minH

        return imgHeight * aspectRatio to imgHeight
    }
}
