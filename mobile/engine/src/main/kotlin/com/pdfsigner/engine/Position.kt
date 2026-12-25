package com.pdfsigner.engine

/**
 * Port of `src/core/position.py` (`compute_signature_position`).
 * Returns the image rect in top-down page coordinates.
 */
internal object Position {

    fun computeSignaturePosition(
        placeholder: PdfRect,
        spaceRect: PdfRect?,
        alignment: AlignmentBlock,
        imgWidth: Float,
        imgHeight: Float,
        nameRect: PdfRect?,
        upperBoundary: Float?,
        lowerBoundary: Float?,
    ): PdfRect {
        val x0 = when (alignment.align) {
            Align.CENTER -> alignment.blockX0 + (alignment.blockWidth - imgWidth) / 2
            Align.LEFT -> placeholder.x0 + LEFT_MARGIN
            null -> placeholder.x0
        }

        var y0: Float
        if (spaceRect != null) {
            var upperY: Float
            var lowerY: Float
            if (spaceRect.y0 >= placeholder.y1) {
                upperY = placeholder.y1
                lowerY = nameRect?.y0 ?: spaceRect.y1
            } else {
                upperY = spaceRect.y0
                lowerY = placeholder.y0
            }

            if (upperBoundary != null && lowerBoundary != null) {
                upperY = upperBoundary
                lowerY = lowerBoundary
            }

            val centerY = (upperY + lowerY) / 2
            y0 = centerY - imgHeight / 2

            if (nameRect != null && y0 + imgHeight > nameRect.y0) {
                y0 = nameRect.y0 - imgHeight - SPACE_BOTTOM_MARGIN
            }
        } else {
            y0 = placeholder.y1 + TOP_PADDING
        }

        return PdfRect(x0, y0, x0 + imgWidth, y0 + imgHeight)
    }
}
