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
data class PlaceholderDecision(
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
data class PageResult(
    val page: Int,                       // 1-based, like dump_golden
    val pageSize: Pair<Float, Float>,
    val placeholderRects: List<PdfRect>,
    val nameRects: List<PdfRect>,
    val blocks: List<ParsedBlock>,
    val decisions: List<PlaceholderDecision>,
)

/**
 * Output of [Pipeline.processPdf]. A regular class, not a data class:
 * [outputPdf] is a ByteArray, whose `equals` is identity — a data class
 * would advertise value equality it cannot provide.
 */
class SignResult(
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
object Pipeline {

    /**
     * Sign every `{{SIGNATURE}}` placeholder in [pdfBytes].
     *
     * Input is untrusted: size, PDF header and signer-name length are
     * checked up front, and the page count is capped before any page work
     * ([SignLimits]). Every failure is reported as a [SignException] so the
     * app can show a specific message (review S1/S2).
     */
    fun processPdf(
        pdfBytes: ByteArray,
        signerName: String,
        signature: SignatureImage,
        limits: SignLimits = SignLimits.DEFAULT,
    ): SignResult = withDocument(pdfBytes, signerName, limits) { doc ->
        processDocument(doc, signerName, signature)
    }

    /**
     * Analyze [pdfBytes] without mutating it: for every page that contains
     * placeholders, report the placeholder rects and the exact signature
     * image rect [processPdf] will draw. Same input validation and
     * [SignException] failures as [processPdf].
     *
     * Used by the app's preview step; pages without placeholders are
     * omitted from [PreviewResult.pages].
     */
    fun analyzePdf(
        pdfBytes: ByteArray,
        signerName: String,
        signature: SignatureImage,
        limits: SignLimits = SignLimits.DEFAULT,
    ): PreviewResult = withDocument(pdfBytes, signerName, limits) { doc ->
        val pages = mutableListOf<PagePreview>()
        for (pageIndex in 0 until doc.numberOfPages) {
            val page = doc.getPage(pageIndex)
            val analysis = analyzePage(page, signerName, signature) ?: continue
            pages += PagePreview(
                page = pageIndex + 1,
                pageSize = analysis.pageSize,
                rotation = analysis.rotation,
                placeholders = analysis.decisions.map {
                    PreviewPlaceholder(it.ph, it.imageRect)
                },
            )
        }
        PreviewResult(doc.numberOfPages, pages)
    }

    /**
     * Shared input validation + load + error mapping for [processPdf] and
     * [analyzePdf]: size / header / signer-name length before parsing, page
     * count before any page work, parse failures as [SignException.Corrupt]
     * and everything else as [SignException.EngineFailure].
     */
    private fun <T> withDocument(
        pdfBytes: ByteArray,
        signerName: String,
        limits: SignLimits,
        block: (PDDocument) -> T,
    ): T {
        if (pdfBytes.size.toLong() > limits.maxInputBytes) {
            throw SignException.TooLarge(pdfBytes.size.toLong(), limits.maxInputBytes)
        }
        if (!hasPdfHeader(pdfBytes)) throw SignException.NotAPdf()
        if (signerName.length > limits.maxSignerNameChars) {
            throw SignException.InvalidSignerName(signerName.length, limits.maxSignerNameChars)
        }
        val doc = try {
            Loader.loadPDF(pdfBytes)
        } catch (e: Exception) {
            throw SignException.Corrupt(e)
        }
        return try {
            doc.use {
                if (doc.numberOfPages > limits.maxPages) {
                    throw SignException.TooManyPages(doc.numberOfPages, limits.maxPages)
                }
                block(doc)
            }
        } catch (e: SignException) {
            throw e
        } catch (e: Exception) {
            throw SignException.EngineFailure(e)
        }
    }

    /** Server parity: `validate_pdf_header` requires an exact `%PDF-` prefix. */
    private fun hasPdfHeader(bytes: ByteArray): Boolean =
        bytes.size >= 5 &&
            bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[4] == '-'.code.toByte()

    /** Per-page search + layout + decision chain, shared by sign and preview. */
    private class PageAnalysis(
        val pageSize: Pair<Float, Float>,
        val rotation: Int,
        val blocks: List<ParsedBlock>,
        val placeholderRects: List<PdfRect>,
        val nameRects: List<PdfRect>,
        val decisions: List<PlaceholderDecision>,
    )

    /** Returns null when the page has no placeholders (preview skips it). */
    private fun analyzePage(
        page: PDPage,
        signerName: String,
        signature: SignatureImage,
    ): PageAnalysis? {
        val extractor = StreamOrderExtractor()
        extractor.processPage(page)
        val rawBlocks = MuPdfGrouper.group(extractor.chars)

        val phRects = TextSearch.search(rawBlocks, PLACEHOLDER)
        if (phRects.isEmpty()) return null

        val layout = PageLayout.fromRaw(rawBlocks)
        val nameRects = TextSearch.search(rawBlocks, signerName)
        val allTextRects = layout.blocks.flatMap { b -> b.lines.map { it.rect } }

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
                ph, spaceRect, signature.aspectRatio, upperBoundary, lowerBoundary,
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
        }

        val rawRot = ((page.rotation % 360) + 360) % 360
        val rotation = if (rawRot % 90 == 0) rawRot else 0
        return PageAnalysis(
            pageSize = page.cropBox.width to page.cropBox.height,
            rotation = rotation,
            blocks = layout.blocks,
            placeholderRects = phRects,
            nameRects = nameRects,
            decisions = decisions,
        )
    }

    private fun processDocument(
        doc: PDDocument,
        signerName: String,
        signature: SignatureImage,
    ): SignResult {
        Sanitizer.stripActiveContent(doc)
        val pageResults = mutableListOf<PageResult>()
        var signatureXObject: PDImageXObject? = null // one per document
        for (pageIndex in 0 until doc.numberOfPages) {
            val page = doc.getPage(pageIndex)
            val analysis = analyzePage(page, signerName, signature) ?: continue

            // Content-stream surgery removes every placeholder glyph on
            // the page — before any of our content is appended
            // (setContents replaces the whole /Contents array).
            stripPlaceholders(doc, page)

            // --- mutation (writer.py): fill + image -------------
            // One appended content stream and one shared image XObject
            // for the whole document (was: one of each per placeholder).
            if (analysis.decisions.isNotEmpty()) {
                val img = signatureXObject
                    ?: makeImageXObject(doc, signature).also { signatureXObject = it }
                writeSignatures(doc, page, analysis.decisions, img)
            }

            pageResults += PageResult(
                page = pageIndex + 1,
                pageSize = analysis.pageSize,
                placeholderRects = analysis.placeholderRects,
                nameRects = analysis.nameRects,
                blocks = analysis.blocks,
                decisions = analysis.decisions,
            )
        }

        val out = ByteArrayOutputStream()
        doc.save(out)
        return SignResult(out.toByteArray(), pageResults)
    }

    /**
     * White-fill every placeholder region and draw its signature — a single
     * appended content stream for the page.
     *
     * Page space is PyMuPDF's `page.rect`: origin at the crop box top-left,
     * y pointing down. PDFBox's TextPosition normalizes identically (both
     * verified against offset-mediabox/cropbox probes), so raw PDF
     * coordinates are `cropBox`-relative — using `mediaBox` here would shift
     * the fill/image by the box origin on offset pages.
     */
    private fun writeSignatures(
        doc: PDDocument,
        page: PDPage,
        decisions: List<PlaceholderDecision>,
        img: PDImageXObject,
    ) {
        val box = page.cropBox
        PDPageContentStream(
            doc, page, PDPageContentStream.AppendMode.APPEND, true, true,
        ).use { cs ->
            for (d in decisions) {
                // redaction fill parity: white rectangle over the placeholder
                cs.setNonStrokingColor(1f, 1f, 1f)
                cs.addRect(
                    box.lowerLeftX + d.ph.x0, box.upperRightY - d.ph.y1,
                    d.ph.width, d.ph.height,
                )
                cs.fill()

                cs.drawImage(
                    img,
                    box.lowerLeftX + d.imageRect.x0, box.upperRightY - d.imageRect.y1,
                    d.imageRect.width, d.imageRect.height,
                )
            }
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
     * is an array. Array elements arrive as `COSObject` wrappers after a
     * reload, so they must be resolved with `getObject(i)`; the raw `get(i)`
     * returns the wrapper and every stream would be silently skipped.
     */
    private fun readPageContents(page: PDPage): ByteArray? {
        val item = page.cosObject.getDictionaryObject(COSName.CONTENTS) ?: return null
        return when (item) {
            is COSStream -> item.createInputStream().use { it.readBytes() }
            is COSArray -> {
                val out = ByteArrayOutputStream()
                for (i in 0 until item.size()) {
                    val s = item.getObject(i) as? COSStream ?: continue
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
