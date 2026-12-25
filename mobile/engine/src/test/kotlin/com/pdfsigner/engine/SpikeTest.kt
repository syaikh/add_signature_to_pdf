package com.pdfsigner.engine

import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.PDFRenderer
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * M1 spike on the JVM: exercises the same code the app runs on-device,
 * against a real fixture PDF from the repo's input/ folder (skipped when
 * fixtures are absent, e.g. in CI).
 *
 * The blue-pixel render check proves the signature XObject + SMask were
 * embedded correctly and the output still renders.
 */
class SpikeTest {

    /** 64x32 blue signature with a transparent border. */
    private fun signatureImage(): Spike.SignatureImage {
        val w = 64
        val h = 32
        val rgb = ByteArray(w * h * 3)
        val alpha = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val opaque = x in 4..59 && y in 4..27
                rgb[i * 3 + 2] = if (opaque) 0xFF.toByte() else 0 // blue
                alpha[i] = if (opaque) 0xFF.toByte() else 0
            }
        }
        return Spike.SignatureImage(w, h, rgb, alpha)
    }

    private fun assertRendersWithSignature(pdf: ByteArray, label: String) {
        Loader.loadPDF(pdf).use { doc ->
            val img = PDFRenderer(doc).renderImage(0, 1f)
            var blue = 0
            for (y in 0 until img.height step 3) {
                for (x in 0 until img.width step 3) {
                    val c = img.getRGB(x, y)
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    if (r < 80 && g < 80 && b > 200) blue++
                }
            }
            println("$label: rendered ${img.width}x${img.height}, blue pixels=$blue")
            assertTrue("$label: signature image not visible in render", blue > 50)
        }
    }

    private fun fixturePdfs(): List<File> {
        val dir = System.getProperty("fixtures.dir") ?: return emptyList()
        return File(dir).listFiles { f -> f.extension.equals("pdf", true) }?.toList() ?: emptyList()
    }

    @Test
    fun spikeOnSamplePdf() {
        try {
            val result = Spike.run(Spike.createSamplePdf(), signatureImage())
            result.log.forEach(::println)
            assertTrue(result.outputPdf.isNotEmpty())
            assertRendersWithSignature(result.outputPdf, "sample")
        } catch (e: IllegalStateException) {
            println(e.message)
            throw e
        }
    }

    @Test
    fun spikeOnRealFixture() {
        val fixtures = fixturePdfs()
        assumeTrue("no fixture PDFs in input/", fixtures.isNotEmpty())
        for (pdf in fixtures) {
            println("=== ${pdf.name} ===")
            try {
                val result = Spike.run(pdf.readBytes(), signatureImage())
                result.log.forEach(::println)
                assertTrue(result.outputPdf.isNotEmpty())
                assertRendersWithSignature(result.outputPdf, pdf.name)

                // M1 acceptance: rect parity with PyMuPDF ground truth for the
                // Majeeda fixture (top-down page coords, measured via
                // page.get_text("dict") on the unmodified file).
                if (pdf.name.contains("Majeeda")) {
                    val hit = result.hits.single()
                    val expected = floatArrayOf(405.19f, 654.12f, 472.47f, 664.08f)
                    val actual = floatArrayOf(hit.x0, hit.y0, hit.x1, hit.y1)
                    println("  parity expected=[${expected.joinToString()}] actual=[${actual.joinToString()}]")
                    for (i in expected.indices) {
                        assertTrue(
                            "rect component $i: expected ${expected[i]}, got ${actual[i]}",
                            kotlin.math.abs(expected[i] - actual[i]) < 1.5f,
                        )
                    }
                }
            } catch (e: IllegalStateException) {
                println(e.message)
                throw e
            }
        }
    }
}
