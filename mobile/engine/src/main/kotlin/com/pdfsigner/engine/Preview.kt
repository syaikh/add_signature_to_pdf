package com.pdfsigner.engine

/** One placeholder on a page and the image rect [Pipeline.processPdf] would draw. */
data class PreviewPlaceholder(
    val placeholderRect: PdfRect,
    val imageRect: PdfRect,
)

/** One page that contains at least one placeholder. */
data class PagePreview(
    val page: Int,                    // 1-based
    val pageSize: Pair<Float, Float>, // crop box width × height (unrotated)
    val rotation: Int,                // normalized 0 / 90 / 180 / 270
    val placeholders: List<PreviewPlaceholder>,
)

/**
 * Output of [Pipeline.analyzePdf]. Only pages with placeholders appear in
 * [pages]; [totalPages] counts every page in the document.
 */
data class PreviewResult(
    val totalPages: Int,
    val pages: List<PagePreview>,
)
