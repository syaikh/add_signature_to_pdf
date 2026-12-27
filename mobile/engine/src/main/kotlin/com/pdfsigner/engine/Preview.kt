package com.pdfsigner.engine

import java.util.concurrent.CancellationException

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

/** Extracted page data that depends only on the parsed PDF, not on the
 * signer name or signature image. Kept per placeholder page so preview
 * updates (typing a name / changing a signature) don't re-parse the PDF. */
internal class PreviewBlueprint(
    val page: Int,
    val pageSize: Pair<Float, Float>,
    val rotation: Int,
    val rawBlocks: List<RawBlock>,
    val layout: PageLayout,
    val placeholderRects: List<PdfRect>,
    val allTextRects: List<PdfRect>,
)

/**
 * Reusable preview analysis for one PDF. [preparePreview][Pipeline.preparePreview]
 * extracts and caches the document's placeholder-page text blocks;
 * [resolve] cheaply recomputes name matches and signature placement for a
 * new signer name or signature image without reopening the PDF.
 */
class PreviewSession internal constructor(
    val totalPages: Int,
    private val limits: SignLimits,
    private val blueprints: List<PreviewBlueprint>,
) {
    fun resolve(
        signerName: String,
        signature: SignatureImage,
        cancelled: () -> Boolean = { false },
    ): PreviewResult {
        if (signerName.length > limits.maxSignerNameChars) {
            throw SignException.InvalidSignerName(signerName.length, limits.maxSignerNameChars)
        }
        val pages = mutableListOf<PagePreview>()
        for (bp in blueprints) {
            if (cancelled()) throw CancellationException("Preview cancelled")
            val nameRects = TextSearch.search(bp.rawBlocks, signerName)
            val decisions = Pipeline.computeDecisions(bp, nameRects, signature)
            pages += PagePreview(
                page = bp.page,
                pageSize = bp.pageSize,
                rotation = bp.rotation,
                placeholders = decisions.map { PreviewPlaceholder(it.ph, it.imageRect) },
            )
        }
        return PreviewResult(totalPages, pages)
    }
}
