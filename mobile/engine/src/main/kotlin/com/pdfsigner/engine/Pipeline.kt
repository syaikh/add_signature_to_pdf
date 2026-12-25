package com.pdfsigner.engine

import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDStream
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.text.StreamOrderExtractor
import org.apache.pdfbox.Loader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** One placeholder's full decision chain (mirrors dump_golden.py fields). */
internal data class PlaceholderDecision(
    val ph: PdfRect,
    val spaceAbove: PdfRect?,
    val spaceBelow: PdfRect?,
    val nameRect: PdfRect?,
    val textAboveRect: PdfRect?,
    val spaceRect: PdfRect?,
    val upperBoundary: Float?,
    val lowerBoundary: Float?,
    val imgWidth: Float,
    val imgHeight: Float,
    val alignment: AlignmentBlock,
    val imageRect: PdfRect,
)

/** Everything the parity test inspects for one page that has placeholders. */
internal data class PageResult(
    val page: Int,                       // 1-based, like dump_golden
    val pageSize: Pair<Float, Float>,
    val placeholderRects: List<PdfRect>,
    val nameRects: List<PdfRect>,
    val blocks: List<ParsedBlock>,
    val decisions: List<PlaceholderDecision>,
)

internal data class SignResult(
    val outputPdf: ByteArray,
    val pages: List<PageResult>,
)

/**
 * Port of `src/processing/pipeline.py` + `src/pdf/writer.py`.
 *
 * Per page: extract glyphs in stream order, group them with the MuPDF
 * device rule, search for placeholders and the signer name on that text
 * (search semantics: [TextSearch]), run the exact decision chain, then
 * mutate — content-stream surgery removes the placeholder glyphs
 * ([ContentSurgery], PDFBox has no redaction API), a white rect fills the
 * placeholder region (PyMuPDF redaction fill), and the signature image is
 * drawn at the computed rect.
 *
 * All searches and the layout run BEFORE any mutation, exactly like the
 * Python pipeline (which collects `placeholder_rects`/`layout`/`name_rects`
 * before its redaction loop).
 */
internal object Pipeline {

    fun processPdf(
        pdfBytes: ByteArray,
        signerName: String,
        signature: SignatureImage,
        aspectRatio: Float,
    ): SignResult {
        val pageResults = mutableListOf<PageResult>()
        Loader.loadPDF(pdfBytes).use { doc ->
            for (pageIndex in 0 until doc.numberOfPages) {
                val page = doc.getPage(pageIndex)

                val extractor = StreamOrderExtractor()
                extractor.processPage(page)
                val blocks = MuPdfGrouper.group(extractor.chars)

                val phRects = TextSearch.search(blocks, PLACEHOLDER)
                if (phRects.isEmpty()) continue

                val layout = PageLayout.fromRaw(blocks)
                val nameRects = TextSearch.search(blocks, signerName)
                val allTextRects = layout.blocks.flatMap { b -> b.lines.map { it.rect } }

                // Content-stream surgery removes every placeholder glyph on
                // the page — before any of our content is appended
                // (setContents replaces the whole /Contents array).
                stripPlaceholders(doc, page)

                val decisions = mutableListOf<PlaceholderDecision>()
                for (ph in phRects) {
                    val spaceAbove = SpaceFinder.findSpaceAbovePlaceholder(ph, allTextRects)
                    val spaceBelow = SpaceFinder.findSpaceBelowPlaceholder(ph, allTextRects)
                    val nameRect = SpaceFinder.findNearestRectBelow(ph, nameRects)
                    val textAboveRect = SpaceFinder.findNearestRectAbove(ph, allTextRects)

                    val spaceRect: PdfRect? = when {
                        spaceAbove != null && spaceBelow != null ->
                            if (spaceBelow.height > spaceAbove.height) spaceBelow else spaceAbove
                        spaceBelow != null -> spaceBelow
                        spaceAbove != null -> spaceAbove
                        else -> null
                    }

                    var upperBoundary: Float? = null
                    var lowerBoundary: Float? = null
                    if (spaceRect != null) {
                        upperBoundary = textAboveRect?.y1 ?: spaceRect.y0
                        lowerBoundary = if (spaceRect.y0 >= ph.y1) {
                            nameRect?.y0 ?: spaceRect.y1
                        } else {
                            nameRect?.y0 ?: ph.y0
                        }
                    }

                    val (imgWidth, imgHeight) = Dimensions.computeImgDimensions(
                        ph, spaceRect, aspectRatio, upperBoundary, lowerBoundary,
                    )
                    val alignment = layout.getAlignmentBlock(ph)
                    val imageRect = Position.computeSignaturePosition(
                        ph, spaceRect, alignment, imgWidth, imgHeight,
                        nameRect, upperBoundary, lowerBoundary,
                    )
                    decisions += PlaceholderDecision(
                        ph, spaceAbove, spaceBelow, nameRect, textAboveRect, spaceRect,
                        upperBoundary, lowerBoundary, imgWidth, imgHeight,
                        alignment, imageRect,
                    )

                    // --- mutation (writer.py): fill + image -------------
                    writeSignature(doc, page, ph, imageRect, signature)
                }

                pageResults += PageResult(
                    page = pageIndex + 1,
                    pageSize = page.mediaBox.width to page.mediaBox.height,
                    placeholderRects = phRects,
                    nameRects = nameRects,
                    blocks = layout.blocks,
                    decisions = decisions,
                )
            }

            val out = ByteArrayOutputStream()
            doc.save(out)
            return SignResult(out.toByteArray(), pageResults)
        }
    }

    /** White-fill the placeholder region, then draw the signature at [imageRect]. */
    private fun writeSignature(
        doc: PDDocument,
        page: PDPage,
        ph: PdfRect,
        imageRect: PdfRect,
        signature: SignatureImage,
    ) {
        val top = page.mediaBox.height // top-down y → PDF y (origin-0 pages)
        PDPageContentStream(
            doc, page, PDPageContentStream.AppendMode.APPEND, true, true,
        ).use { cs ->
            // redaction fill parity: white rectangle over the placeholder
            cs.setNonStrokingColor(1f, 1f, 1f)
            cs.addRect(ph.x0, top - ph.y1, ph.width, ph.height)
            cs.fill()

            val img = makeImageXObject(doc, signature)
            cs.drawImage(
                img,
                imageRect.x0, top - imageRect.y1,
                imageRect.width, imageRect.height,
            )
        }
    }

    private fun stripPlaceholders(doc: PDDocument, page: PDPage) {
        val decoded = readPageContents(page) ?: return
        val patched = ContentSurgery.strip(page, decoded)
        if (patched !== decoded) {
            page.setContents(PDStream(doc, ByteArrayInputStream(patched)))
        }
    }

    /**
     * Decoded (decompressed) content of a page — concatenated when /Contents
     * is an array (same helper the M1 spike used).
     */
    private fun readPageContents(page: PDPage): ByteArray? {
        val item = page.cosObject.getDictionaryObject(COSName.CONTENTS) ?: return null
        return when (item) {
            is COSStream -> item.createInputStream().use { it.readBytes() }
            is COSArray -> {
                val out = ByteArrayOutputStream()
                for (i in 0 until item.size()) {
                    val s = item.get(i) as? COSStream ?: continue
                    s.createInputStream().use { it.copyTo(out) }
                }
                out.toByteArray()
            }
            else -> null
        }
    }

    /** Raw-pixel XObject + alpha SMask — no java.awt / ImageIO involved. */
    private fun makeImageXObject(doc: PDDocument, sig: SignatureImage): PDImageXObject {
        val img = PDImageXObject(
            doc, ByteArrayInputStream(sig.rgb), null,
            sig.width, sig.height, 8, PDDeviceRGB.INSTANCE,
        )
        val alpha = sig.alpha
        if (alpha != null) {
            val smask = PDImageXObject(
                doc, ByteArrayInputStream(alpha), null,
                sig.width, sig.height, 8, PDDeviceGray.INSTANCE,
            )
            img.cosObject.setItem(COSName.SMASK, smask.cosObject)
        }
        return img
    }
}
