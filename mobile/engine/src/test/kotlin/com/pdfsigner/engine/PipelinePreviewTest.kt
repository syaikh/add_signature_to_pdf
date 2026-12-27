package com.pdfsigner.engine

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * M4 preview API: [Pipeline.analyzePdf] must report the exact same page,
 * placeholder and signature rects that [Pipeline.processPdf] will use,
 * without mutating the document, and share its input guards.
 */
class PipelinePreviewTest {

    private val signature = SignatureImage.fromArgbPixels(
        IntArray(40 * 20) { i -> if (i % 40 in 5..35) 0xFF0000FF.toInt() else 0xFFFFFFFF.toInt() },
        width = 40,
        height = 20,
    )

    private fun blankPdf(pages: Int, rotation: Int = 0): ByteArray {
        PDDocument().use { doc ->
            repeat(pages) {
                val page = PDPage()
                if (rotation != 0) page.rotation = rotation
                doc.addPage(page)
            }
            val out = ByteArrayOutputStream()
            doc.save(out)
            return out.toByteArray()
        }
    }

    private fun placeholderPdf(rotation: Int = 0): ByteArray {
        PDDocument().use { doc ->
            val page = PDPage()
            if (rotation != 0) page.rotation = rotation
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
            return out.toByteArray()
        }
    }

    private fun compareWithSign(pdf: ByteArray, signer: String) {
        val bytes = pdf.copyOf()
        val preview = Pipeline.analyzePdf(bytes, signer, signature)
        assertTrue("analyzePdf mutated input", bytes.contentEquals(pdf))
        val signed = Pipeline.processPdf(pdf, signer, signature)
        val totalPages = Loader.loadPDF(pdf).use { it.numberOfPages }
        assertEquals("totalPages", totalPages, preview.totalPages)
        assertEquals("placeholder page count", signed.pages.size, preview.pages.size)
        signed.pages.forEachIndexed { i, page ->
            val p = preview.pages[i]
            assertEquals("page number", page.page, p.page)
            assertEquals("page width", page.pageSize.first, p.pageSize.first, 0f)
            assertEquals("page height", page.pageSize.second, p.pageSize.second, 0f)
            assertEquals("placeholder count", page.placeholderRects.size, p.placeholders.size)
            page.placeholderRects.forEachIndexed { j, ph ->
                assertEquals("placeholder rect", ph, p.placeholders[j].placeholderRect)
                assertEquals("image rect", page.decisions[j].imageRect, p.placeholders[j].imageRect)
            }
        }
    }

    @Test
    fun fixturesPreviewMatchesSignResult() {
        val dir = System.getProperty("fixtures.dir")?.let(::File)
        val files = dir?.listFiles { f -> f.extension.equals("pdf", true) }
            ?.sortedBy { it.name } ?: emptyList()
        assumeTrue("fixture PDFs absent (input/ is git-ignored)", files.isNotEmpty())
        val stream = javaClass.getResourceAsStream("/golden/manifest.json")
            ?: error("missing golden/manifest.json")
        val entries = Json.parse(stream.readBytes().decodeToString())["fixtures"].arr()
            .associate { it["file"].str() to it["signer"].str() }
        var checked = 0
        for (file in files) {
            val signer = entries[file.name] ?: continue
            compareWithSign(file.readBytes(), signer)
            checked++
        }
        assertTrue("no manifest fixture matched local input files", checked > 0)
    }

    @Test
    fun syntheticPlaceholderPreviewMatchesSignResult() {
        val pdf = placeholderPdf()
        compareWithSign(pdf, "Alice")
        val preview = Pipeline.analyzePdf(pdf, "Alice", signature)
        assertEquals(1, preview.totalPages)
        assertEquals(1, preview.pages.size)
        assertEquals(1, preview.pages[0].page)
        assertEquals(0, preview.pages[0].rotation)
        assertEquals(1, preview.pages[0].placeholders.size)
        assertTrue(!preview.pages[0].placeholders[0].imageRect.isEmpty)
    }

    @Test
    fun rotationIsReported() {
        val p0 = Pipeline.analyzePdf(placeholderPdf(0), "Alice", signature).pages.single()
        assertEquals(0, p0.rotation)
        val p90 = Pipeline.analyzePdf(placeholderPdf(90), "Alice", signature).pages.single()
        assertEquals(90, p90.rotation)
        assertEquals(90, Pipeline.analyzePdf(placeholderPdf(450), "Alice", signature).pages.single().rotation)
    }

    @Test
    fun pagesWithoutPlaceholdersAreOmittedButCounted() {
        val preview = Pipeline.analyzePdf(blankPdf(pages = 3), "Alice", signature)
        assertEquals(3, preview.totalPages)
        assertTrue(preview.pages.isEmpty())
    }

    @Test
    fun previewSessionReusesParsedDocumentAcrossNamesAndSignatures() {
        val pdf = placeholderPdf()
        val session = Pipeline.preparePreview(pdf)
        assertEquals(Pipeline.analyzePdf(pdf, "Alice", signature), session.resolve("Alice", signature))
        assertEquals(Pipeline.analyzePdf(pdf, "Bob", signature), session.resolve("Bob", signature))
        assertThrows(SignException.InvalidSignerName::class.java) {
            session.resolve("x".repeat(201), signature)
        }
    }

    @Test
    fun filePreviewSessionMatchesBytesSession() {
        val dir = File(System.getProperty("java.io.tmpdir"), "pdfsigner-preview-${System.nanoTime()}")
        assertTrue(dir.mkdirs())
        try {
            val pdf = placeholderPdf()
            val file = File(dir, "preview.pdf").apply { writeBytes(pdf) }
            val session = Pipeline.preparePreview(file)
            assertEquals(
                Pipeline.analyzePdf(pdf, "Alice", signature),
                session.resolve("Alice", signature),
            )
            assertThrows(java.util.concurrent.CancellationException::class.java) {
                Pipeline.preparePreview(pdf, cancelled = { true })
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun analyzeEnforcesSameInputGuards() {
        val pdf = blankPdf(pages = 2)
        assertThrows(SignException.NotAPdf::class.java) {
            Pipeline.analyzePdf("hello".toByteArray(), "Alice", signature)
        }
        assertThrows(SignException.TooLarge::class.java) {
            Pipeline.analyzePdf(pdf, "Alice", signature, SignLimits(maxInputBytes = 10))
        }
        assertThrows(SignException.TooManyPages::class.java) {
            Pipeline.analyzePdf(pdf, "Alice", signature, SignLimits(maxPages = 1))
        }
        assertThrows(SignException.InvalidSignerName::class.java) {
            Pipeline.analyzePdf(pdf, "x".repeat(201), signature)
        }
        assertThrows(SignException.Corrupt::class.java) {
            Pipeline.analyzePdf("%PDF-1.4\nnot a pdf".toByteArray(), "Alice", signature)
        }
    }
}
