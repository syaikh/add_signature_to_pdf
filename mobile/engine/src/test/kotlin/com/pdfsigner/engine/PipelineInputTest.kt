package com.pdfsigner.engine

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Untrusted-input boundary (review S1/S2): every rejection is a typed
 * [SignException] and limits are enforced before page work.
 */
class PipelineInputTest {

    private val signature = SignatureImage.fromArgbPixels(
        intArrayOf(0xFF000000.toInt()), width = 1, height = 1,
    )

    private fun blankPdf(pages: Int): ByteArray {
        PDDocument().use { doc ->
            repeat(pages) { doc.addPage(PDPage()) }
            val out = ByteArrayOutputStream()
            doc.save(out)
            return out.toByteArray()
        }
    }

    @Test
    fun headerlessInputIsNotAPdf() {
        assertThrows(SignException.NotAPdf::class.java) {
            Pipeline.processPdf("hello world".toByteArray(), "Alice", signature)
        }
    }

    @Test
    fun tooLargeRejectedBeforeParsing() {
        val pdf = blankPdf(1)
        assertTrue(pdf.size > 10)
        val e = assertThrows(SignException.TooLarge::class.java) {
            Pipeline.processPdf(pdf, "Alice", signature, SignLimits(maxInputBytes = 10))
        }
        assertEquals(pdf.size.toLong(), e.bytes)
        assertEquals(10L, e.limitBytes)
    }

    @Test
    fun tooManyPagesRejectedBeforePageWork() {
        val pdf = blankPdf(2)
        val e = assertThrows(SignException.TooManyPages::class.java) {
            Pipeline.processPdf(pdf, "Alice", signature, SignLimits(maxPages = 1))
        }
        assertEquals(2, e.pages)
        assertEquals(1, e.limitPages)
    }

    @Test
    fun overlongSignerNameRejected() {
        val pdf = blankPdf(1)
        val e = assertThrows(SignException.InvalidSignerName::class.java) {
            Pipeline.processPdf(pdf, "x".repeat(201), signature)
        }
        assertEquals(201, e.length)
        assertEquals(200, e.limit)
    }

    @Test
    fun corruptBodyWrappedAsCorrupt() {
        val garbage = "%PDF-1.4\nthis is not a valid pdf body".toByteArray()
        val e = assertThrows(SignException.Corrupt::class.java) {
            Pipeline.processPdf(garbage, "Alice", signature)
        }
        assertNotNull(e.cause)
    }

    @Test
    fun minimalPdfWithoutPlaceholdersSignsCleanly() {
        val pdf = blankPdf(1)
        val result = Pipeline.processPdf(pdf, "Alice", signature)
        assertTrue(result.pages.isEmpty())
        assertTrue(result.outputPdf.isNotEmpty())
    }

    private fun splitPlaceholderPdf(): ByteArray {
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                cs.newLineAtOffset(72f, 700f)
                cs.showText("{{SIG")
                cs.showText("NATURE}}")
                cs.endText()
            }
            val out = ByteArrayOutputStream()
            doc.save(out)
            return out.toByteArray()
        }
    }

    @Test
    fun placeholderSplitAcrossSeparateTjOperatorsIsRemoved() {
        val pdf = splitPlaceholderPdf()
        val result = Pipeline.processPdf(pdf, "Alice", signature)
        assertEquals(1, result.pages.sumOf { it.placeholderRects.size })
        Loader.loadPDF(result.outputPdf).use { doc ->
            val text = PDFTextStripper().getText(doc)
            assertFalse(text.contains(PLACEHOLDER))
        }
    }

    @Test
    fun filePipelineSignsToFileAndSkipsSavingNoPlaceholderDocs() {
        val dir = File(System.getProperty("java.io.tmpdir"), "pdfsigner-test-${System.nanoTime()}")
        assertTrue(dir.mkdirs())
        try {
            val input = File(dir, "input.pdf")
            val output = File(dir, "output.pdf")
            // Build a regular single-Tj placeholder PDF for the success path.
            val good = PDDocument().use { doc ->
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    cs.newLineAtOffset(72f, 700f)
                    cs.showText("{{SIGNATURE}}")
                    cs.endText()
                }
                val out = ByteArrayOutputStream()
                doc.save(out)
                out.toByteArray()
            }
            input.writeBytes(good)
            val result = Pipeline.processPdfToFile(input, output, "Alice", signature)
            assertEquals(1, result.placeholderCount)
            assertEquals(1, result.signedPageCount)
            assertTrue(output.exists())
            val text = Loader.loadPDF(output).use { PDFTextStripper().getText(it) }
            assertFalse(text.contains(PLACEHOLDER))

            val noPhIn = File(dir, "blank.pdf")
            val noPhOut = File(dir, "blank_out.pdf")
            noPhIn.writeBytes(blankPdf(1))
            val skipped = Pipeline.processPdfToFile(noPhIn, noPhOut, "Alice", signature)
            assertEquals(0, skipped.placeholderCount)
            assertEquals(0, skipped.signedPageCount)
            assertFalse("no output should be written for no-placeholder PDF", noPhOut.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
