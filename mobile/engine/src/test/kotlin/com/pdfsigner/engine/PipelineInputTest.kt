package com.pdfsigner.engine

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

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
}
