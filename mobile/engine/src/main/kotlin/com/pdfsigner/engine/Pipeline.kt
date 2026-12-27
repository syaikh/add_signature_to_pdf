package com.pdfsigner.engine

import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDStream
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.text.StreamOrderExtractor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException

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

/** Lean result of [Pipeline.processPdfToFile] — no output bytes or page model. */
data class SignFileResult(
    val placeholderCount: Int,
    val signedPageCount: Int,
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

    /** Hard cap on a page's decoded content stream(s) during surgery. */
    private const val MAX_PAGE_CONTENT_BYTES = 8L * 1024 * 1024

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
    ): SignResult = withDocumentBytes(pdfBytes, signerName, limits) { doc ->
        val pages = processDocument(doc, signerName, signature)
        val out = ByteArrayOutputStream()
        doc.save(out)
        SignResult(out.toByteArray(), pages)
    }

    /**
     * File-to-file signing for mobile: PDFBox reads the input file and spills
     * decompressed stream caches to temp files instead of holding the whole
     * PDF in the heap, and the output is written straight to [outputFile].
     *
     * When the document has no placeholders, nothing is written to
     * [outputFile] and `placeholderCount == 0` is returned (the app skips
     * those files anyway).
     */
    fun processPdfToFile(
        inputFile: File,
        outputFile: File,
        signerName: String,
        signature: SignatureImage,
        limits: SignLimits = SignLimits.DEFAULT,
    ): SignFileResult = withDocumentFile(inputFile, signerName, limits) { doc ->
        val pages = processDocument(doc, signerName, signature)
        val placeholderCount = pages.sumOf { it.decisions.size }
        if (placeholderCount > 0) {
            doc.save(outputFile)
        }
        SignFileResult(placeholderCount, pages.size)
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
    ): PreviewResult = withDocumentBytes(pdfBytes, signerName, limits) { doc ->
        val blueprints = buildPreviewBlueprints(doc, cancelled = { false })
        PreviewSession(doc.numberOfPages, limits, blueprints).resolve(signerName, signature)
    }

    /**
     * Parse [pdfBytes] once and return a reusable [PreviewSession]. The
     * session keeps only placeholder-page text blocks; name/signature edits
     * call [PreviewSession.resolve] without reopening the PDF.
     */
    fun preparePreview(
        pdfBytes: ByteArray,
        limits: SignLimits = SignLimits.DEFAULT,
        cancelled: () -> Boolean = { false },
    ): PreviewSession = withDocumentBytes(pdfBytes, null, limits) { doc ->
        PreviewSession(doc.numberOfPages, limits, buildPreviewBlueprints(doc, cancelled))
    }

    /** File-based variant of [preparePreview] (temp-file stream cache). */
    fun preparePreview(
        inputFile: File,
        limits: SignLimits = SignLimits.DEFAULT,
        cancelled: () -> Boolean = { false },
    ): PreviewSession = withDocumentFile(inputFile, null, limits) { doc ->
        PreviewSession(doc.numberOfPages, limits, buildPreviewBlueprints(doc, cancelled))
    }

    // ---------------------------------------------------------- validation

    private fun <T> withDocumentBytes(
        pdfBytes: ByteArray,
        signerName: String?,
        limits: SignLimits,
        block: (PDDocument) -> T,
    ): T {
        if (pdfBytes.size.toLong() > limits.maxInputBytes) {
            throw SignException.TooLarge(pdfBytes.size.toLong(), limits.maxInputBytes)
        }
        if (!hasPdfHeader(pdfBytes)) throw SignException.NotAPdf()
        validateSignerName(signerName, limits)
        val doc = try {
            Loader.loadPDF(pdfBytes)
        } catch (e: OutOfMemoryError) {
            throw e
        } catch (e: Exception) {
            throw SignException.Corrupt(e)
        } catch (e: Throwable) {
            throw SignException.Corrupt(e)
        }
        return runDocument(doc, limits, block)
    }

    private fun <T> withDocumentFile(
        inputFile: File,
        signerName: String?,
        limits: SignLimits,
        block: (PDDocument) -> T,
    ): T {
        if (inputFile.length() > limits.maxInputBytes) {
            throw SignException.TooLarge(inputFile.length(), limits.maxInputBytes)
        }
        if (!hasPdfHeader(inputFile)) throw SignException.NotAPdf()
        validateSignerName(signerName, limits)
        val doc = try {
            Loader.loadPDF(inputFile, IOUtils.createTempFileOnlyStreamCache())
        } catch (e: OutOfMemoryError) {
            throw e
        } catch (e: Exception) {
            throw SignException.Corrupt(e)
        } catch (e: Throwable) {
            throw SignException.Corrupt(e)
        }
        return runDocument(doc, limits, block)
    }

    private fun validateSignerName(signerName: String?, limits: SignLimits) {
        if (signerName != null && signerName.length > limits.maxSignerNameChars) {
            throw SignException.InvalidSignerName(signerName.length, limits.maxSignerNameChars)
        }
    }

    private fun <T> runDocument(
        doc: PDDocument,
        limits: SignLimits,
        block: (PDDocument) -> T,
    ): T {
        return try {
            doc.use { d ->
                if (d.numberOfPages > limits.maxPages) {
                    throw SignException.TooManyPages(d.numberOfPages, limits.maxPages)
                }
                block(d)
            }
        } catch (e: SignException) {
            throw e
        } catch (e: OutOfMemoryError) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Includes StackOverflowError and other parser failures on
            // hostile input: surface one file failure, not a process crash.
            throw SignException.EngineFailure(e)
        }
    }

    /** Server parity: `validate_pdf_header` requires an exact `%PDF-` prefix. */
    private fun hasPdfHeader(bytes: ByteArray): Boolean =
        bytes.size >= 5 &&
            bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[4] == '-'.code.toByte()

    private fun hasPdfHeader(file: File): Boolean = try {
        FileInputStream(file).use { ins ->
            val head = ByteArray(5)
            var off = 0
            while (off < 5) {
                val n = ins.read(head, off, 5 - off)
                if (n < 0) break
                if (n == 0) break
                off += n
            }
            off == 5 && String(head, Charsets.US_ASCII) == "%PDF-"
        }
    } catch (e: IOException) {
        false
    }

    // ------------------------------------------------------------- preview

    private fun buildPreviewBlueprints(
        doc: PDDocument,
        cancelled: () -> Boolean,
    ): List<PreviewBlueprint> {
        val blueprints = mutableListOf<PreviewBlueprint>()
        for (pageIndex in 0 until doc.numberOfPages) {
            if (cancelled()) throw CancellationException("Preview cancelled")
            val bp = extractBlueprint(doc.getPage(pageIndex), pageIndex + 1) ?: continue
            blueprints += bp
        }
        return blueprints
    }

    /**
     * Extract the name/signature-independent parts of one page. Returns null
     * when the page has no placeholders (preview/signing skip it).
     */
    private fun extractBlueprint(page: PDPage, pageNumber: Int): PreviewBlueprint? {
        val extractor = StreamOrderExtractor()
        extractor.processPage(page)
        val rawBlocks = MuPdfGrouper.group(extractor.chars)

        val phRects = TextSearch.search(rawBlocks, PLACEHOLDER)
        if (phRects.isEmpty()) return null

        val layout = PageLayout.fromRaw(rawBlocks)
        val allTextRects = layout.blocks.flatMap { b -> b.lines.map { it.rect } }
        val rawRot = ((page.rotation % 360) + 360) % 360
        val rotation = if (rawRot % 90 == 0) rawRot else 0
        return PreviewBlueprint(
            page = pageNumber,
            pageSize = page.cropBox.width to page.cropBox.height,
            rotation = rotation,
            rawBlocks = rawBlocks,
            layout = layout,
            placeholderRects = phRects,
            allTextRects = allTextRects,
        )
    }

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
        val bp = extractBlueprint(page, 0) ?: return null
        val nameRects = TextSearch.search(bp.rawBlocks, signerName)
        val decisions = computeDecisions(bp, nameRects, signature)
        return PageAnalysis(
            pageSize = bp.pageSize,
            rotation = bp.rotation,
            blocks = bp.layout.blocks,
            placeholderRects = bp.placeholderRects,
            nameRects = nameRects,
            decisions = decisions,
        )
    }

    /** Runs the decision chain for one page's placeholders. */
    internal fun computeDecisions(
        bp: PreviewBlueprint,
        nameRects: List<PdfRect>,
        signature: SignatureImage,
    ): List<PlaceholderDecision> {
        val decisions = mutableListOf<PlaceholderDecision>()
        for (ph in bp.placeholderRects) {
            val spaceAbove = SpaceFinder.findSpaceAbovePlaceholder(ph, bp.allTextRects)
            val spaceBelow = SpaceFinder.findSpaceBelowPlaceholder(ph, bp.allTextRects)
            val nameRect = SpaceFinder.findNearestRectBelow(ph, nameRects)
            val textAboveRect = SpaceFinder.findNearestRectAbove(ph, bp.allTextRects)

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
            val alignment = bp.layout.getAlignmentBlock(ph)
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
        return decisions
    }

    // ------------------------------------------------------------- signing

    private fun processDocument(
        doc: PDDocument,
        signerName: String,
        signature: SignatureImage,
    ): List<PageResult> {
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
            verifyPlaceholdersRemoved(page)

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
        return pageResults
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
     * Fail closed if the placeholder text is still extractable after
     * surgery (e.g. split across separate `Tj` operators or inside a Form
     * XObject that ContentSurgery does not rewrite). A white rectangle
     * would hide it visually but leave it in the text layer.
     */
    private fun verifyPlaceholdersRemoved(page: PDPage) {
        val extractor = StreamOrderExtractor()
        extractor.processPage(page)
        val remaining = TextSearch.search(MuPdfGrouper.group(extractor.chars), PLACEHOLDER)
        if (remaining.isNotEmpty()) {
            throw SignException.PlaceholderRemovalFailed()
        }
    }

    /**
     * Decoded (decompressed) content of a page — concatenated when /Contents
     * is an array. Array elements arrive as `COSObject` wrappers after a
     * reload, so they must be resolved with `getObject(i)`; the raw `get(i)`
     * returns the wrapper and every stream would be silently skipped.
     * Decoded size is capped to bound decompression bombs.
     */
    private fun readPageContents(page: PDPage): ByteArray? {
        val item = page.cosObject.getDictionaryObject(COSName.CONTENTS) ?: return null
        return when (item) {
            is COSStream -> readStreamBounded(item)
            is COSArray -> {
                val out = ByteArrayOutputStream()
                for (i in 0 until item.size()) {
                    val s = item.getObject(i) as? COSStream ?: continue
                    s.createInputStream().use { copyBounded(it, out) }
                }
                out.toByteArray()
            }
            else -> null
        }
    }

    private fun readStreamBounded(stream: COSStream): ByteArray {
        val out = ByteArrayOutputStream()
        stream.createInputStream().use { copyBounded(it, out) }
        return out.toByteArray()
    }

    private fun copyBounded(input: InputStream, out: ByteArrayOutputStream) {
        val buf = ByteArray(64 * 1024)
        var zeroReads = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) {
                if (++zeroReads > 8) throw IOException("Could not read page content")
                continue
            }
            zeroReads = 0
            if (out.size().toLong() + n > MAX_PAGE_CONTENT_BYTES) {
                throw IOException("Page content stream is too large")
            }
            out.write(buf, 0, n)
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
