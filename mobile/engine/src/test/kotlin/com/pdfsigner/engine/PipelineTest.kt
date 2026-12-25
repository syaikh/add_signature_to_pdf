package com.pdfsigner.engine

import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

/**
 * M2 parity: runs the Kotlin pipeline against every fixture and asserts
 * every intermediate value recorded by `tools/dump_golden.py` (which runs
 * the real Python modules — see the golden JSON on the test classpath).
 *
 * One parameterized test per fixture so the first failure does not hide
 * the rest. Fixture → slug/signer mapping comes from golden/manifest.json
 * (written by dump_golden.py) instead of re-implementing the rules here.
 *
 * Covered per page: page size, placeholder/name search rects, raw layout
 * blocks (incl. whitespace-line filtering), and the full decision chain
 * per placeholder (space lookups, boundaries, dimensions, alignment,
 * final image rect).
 *
 * Rect tolerance 0.01pt (goldens are rounded to 4dp; both engines compute
 * in float32), scalar tolerance 0.01.
 */
@RunWith(Parameterized::class)
class PipelineTest(private val fx: Fixture) {

    /** One fixture to run; [file] is null when input/ is absent → skip. */
    data class Fixture(val file: File?, val slug: String, val signer: String) {
        override fun toString() = file?.name ?: "no-fixtures"
    }

    private val rectTol = 0.01
    private val scalarTol = 0.01

    // --- golden plumbing --------------------------------------------------

    private fun golden(slug: String): JValue {
        val stream = javaClass.getResourceAsStream("/golden/$slug")
            ?: error("missing golden resource /golden/$slug")
        return Json.parse(stream.readBytes().decodeToString())
    }

    /**
     * Signature pattern from the golden's "signature" block — the same
     * values dump_golden.py used (no second copy of the constants here).
     */
    private fun syntheticSignature(g: JValue): SignatureImage {
        val s = g["signature"]
        val w = s["width"].num().toInt()
        val h = s["height"].num().toInt()
        val margin = s["margin"].num().toInt()
        val rgb = ByteArray(w * h * 3) { 0xFF.toByte() } // white
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x >= margin && x < w - margin && y >= margin && y < h - margin) {
                    val i = (y * w + x) * 3
                    rgb[i] = 0
                    rgb[i + 1] = 0
                    rgb[i + 2] = 0xFF.toByte() // blue block
                }
            }
        }
        val alpha = Transparency.alphaOf(
            rgb, w, h, s["threshold"].num().toInt(), s["softness"].num().toInt(),
        )
        return SignatureImage(w, h, rgb, alpha)
    }

    // --- assertion helpers ------------------------------------------------

    private fun assertRect(label: String, expected: PdfRect, actual: PdfRect) {
        val ev = floatArrayOf(expected.x0, expected.y0, expected.x1, expected.y1)
        val av = floatArrayOf(actual.x0, actual.y0, actual.x1, actual.y1)
        for (i in ev.indices) {
            assertEquals("$label component $i", ev[i].toDouble(), av[i].toDouble(), rectTol)
        }
    }

    private fun assertOptRect(label: String, expected: JValue, actual: PdfRect?) {
        if (expected.isNull() || actual == null) {
            assertEquals("$label null-ness", expected.isNull(), actual == null)
        } else {
            assertRect(label, expected.optRect()!!, actual)
        }
    }

    private fun assertScalar(label: String, expected: Float, actual: Float) {
        assertEquals(label, expected.toDouble(), actual.toDouble(), scalarTol)
    }

    private fun assertOptScalar(label: String, expected: Float?, actual: Float?) {
        if (expected == null || actual == null) {
            assertEquals("$label null-ness", expected == null, actual == null)
        } else {
            assertScalar(label, expected, actual)
        }
    }

    // --- the test ---------------------------------------------------------

    @Test
    fun pipelineMatchesGolden() {
        assumeTrue(
            "fixture PDFs absent (input/ is git-ignored) — run tools/dump_golden.py locally",
            fx.file != null,
        )
        val pdf = fx.file!!
        val sl = fx.slug
        val signerName = fx.signer
        println("=== ${pdf.name} → $sl ===")
        val g = golden(sl)
        assertEquals("$sl signer", g["signer"].str(), signerName)

        val sig = syntheticSignature(g)
        assertEquals(
            "$sl aspect_ratio", g["aspect_ratio"].num(), sig.aspectRatio.toDouble(), 1e-6,
        )

        val result = Pipeline.processPdf(pdf.readBytes(), signerName, sig)
        assertTrue("$sl output not empty", result.outputPdf.isNotEmpty())

        // the placeholder must be gone from the output (surgery check)
        Loader.loadPDF(result.outputPdf).use { doc ->
            val text = StringBuilder()
            val stripper = PDFTextStripper()
            for (p in 1..doc.numberOfPages) {
                stripper.startPage = p
                stripper.endPage = p
                text.append(stripper.getText(doc))
            }
            assertTrue(
                "$sl placeholder survived surgery",
                !text.toString().contains(PLACEHOLDER),
            )

            // Writer end-to-end: the signed output must render, with the
            // signature's blue block inside every computed image rect
            // (renderImage is 72dpi → 1 PDF unit = 1 px, top-down).
            val renderer = PDFRenderer(doc)
            for (pageRes in result.pages) {
                val pageImg = renderer.renderImage(pageRes.page - 1)
                for (d in pageRes.decisions) {
                    val r = d.imageRect
                    val x0 = r.x0.toInt().coerceIn(0, pageImg.width - 1)
                    val x1 = r.x1.toInt().coerceIn(x0 + 1, pageImg.width)
                    val y0 = r.y0.toInt().coerceIn(0, pageImg.height - 1)
                    val y1 = r.y1.toInt().coerceIn(y0 + 1, pageImg.height)
                    var blue = 0
                    for (y in y0 until y1) {
                        for (x in x0 until x1) {
                            val c = pageImg.getRGB(x, y)
                            val red = (c shr 16) and 0xFF
                            val green = (c shr 8) and 0xFF
                            val blueCh = c and 0xFF
                            if (blueCh > 180 && red < 120 && green < 120) blue++
                        }
                    }
                    // synthetic signature: blue block covers 90%x75% of
                    // the image rect → expect well over 30% blue pixels
                    val area = (x1 - x0) * (y1 - y0)
                    assertTrue(
                        "$sl p${pageRes.page} image_rect blue $blue/$area",
                        blue > area * 0.3,
                    )
                }
            }
        }

        val pagesG = g["pages"].arr()
        assertEquals("$sl page count", pagesG.size, result.pages.size)

        for ((pageIdx, pageG) in pagesG.withIndex()) {
            val page = result.pages[pageIdx]
            val label = "$sl p${pageG["page"].num().toInt()}"
            assertEquals("$label index", pageG["page"].num().toInt(), page.page)

            val ps = pageG["page_size"].arr()
            assertEquals(
                "$label page_size w",
                ps[0].num(), page.pageSize.first.toDouble(), 0.01,
            )
            assertEquals(
                "$label page_size h",
                ps[1].num(), page.pageSize.second.toDouble(), 0.01,
            )

            val phG = pageG["placeholder_rects"].rectList()
            assertEquals("$label placeholder count", phG.size, page.placeholderRects.size)
            phG.forEachIndexed { i, r ->
                assertRect("$label ph[$i]", r, page.placeholderRects[i])
            }

            val nrG = pageG["name_rects"].rectList()
            assertEquals("$label name_rect count", nrG.size, page.nameRects.size)
            nrG.forEachIndexed { i, r ->
                assertRect("$label name[$i]", r, page.nameRects[i])
            }

            val blocksG = pageG["blocks"].arr()
            assertEquals("$label block count", blocksG.size, page.blocks.size)
            blocksG.forEachIndexed { bi, bG ->
                val block = page.blocks[bi]
                assertRect("$label block[$bi] bbox", bG["bbox"].optRect()!!, block.rect)
                val linesG = bG["lines"].arr()
                assertEquals("$label block[$bi] line count", linesG.size, block.lines.size)
                linesG.forEachIndexed { li, lG ->
                    assertRect(
                        "$label block[$bi] line[$li]",
                        lG["bbox"].optRect()!!, block.lines[li].rect,
                    )
                }
            }

            val decG = pageG["placeholders"].arr()
            assertEquals("$label decision count", decG.size, page.decisions.size)
            decG.forEachIndexed { di, dG ->
                val d = page.decisions[di]
                val dl = "$label decision[$di]"
                assertRect("$dl ph", dG["ph"].optRect()!!, d.ph)
                assertOptRect("$dl space_above", dG["space_above"], d.spaceAbove)
                assertOptRect("$dl space_below", dG["space_below"], d.spaceBelow)
                assertOptRect("$dl name_rect", dG["name_rect"], d.nameRect)
                assertOptRect("$dl text_above_rect", dG["text_above_rect"], d.textAboveRect)
                assertOptRect("$dl space_rect", dG["space_rect"], d.spaceRect)
                assertOptScalar("$dl upper_boundary", dG["upper_boundary"].optNum(), d.upperBoundary)
                assertOptScalar("$dl lower_boundary", dG["lower_boundary"].optNum(), d.lowerBoundary)
                assertScalar("$dl img_width", dG["img_width"].num().toFloat(), d.imgWidth)
                assertScalar("$dl img_height", dG["img_height"].num().toFloat(), d.imgHeight)

                val alG = dG["alignment"]
                assertEquals(
                    "$dl align",
                    alG["align"].optStr(), d.alignment.align?.name,
                )
                assertScalar(
                    "$dl block_x0",
                    alG["block_x0"].num().toFloat(), d.alignment.blockX0,
                )
                assertScalar(
                    "$dl block_x1",
                    alG["block_x1"].num().toFloat(), d.alignment.blockX1,
                )
                assertRect("$dl image_rect", dG["image_rect"].optRect()!!, d.imageRect)
            }
        }
        println("  OK: ${result.pages.size} page(s), " +
            "${result.pages.sumOf { it.decisions.size }} decision(s)")
    }

    companion object {

        private data class ManifestEntry(val file: String, val slug: String, val signer: String)

        /**
         * One parameter per fixture on disk. When input/ is absent (it is
         * git-ignored) a single skip-parameter is emitted so the suite
         * reports *skipped* instead of passing vacuously. A fixture that
         * exists but has no manifest entry fails loudly — the goldens must
         * be regenerated with tools/dump_golden.py first.
         */
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun fixtures(): List<Array<Any?>> {
            val dir = System.getProperty("fixtures.dir")
            val files = dir?.let {
                File(it).listFiles { f -> f.extension.equals("pdf", true) }
                    ?.sortedBy { f -> f.name }
            } ?: emptyList()
            if (files.isEmpty()) {
                return listOf(arrayOf<Any?>(Fixture(null, "", "")))
            }
            val stream = PipelineTest::class.java.getResourceAsStream("/golden/manifest.json")
                ?: error("missing golden/manifest.json — run tools/dump_golden.py")
            val entries = Json.parse(stream.readBytes().decodeToString())["fixtures"].arr()
                .map { ManifestEntry(it["file"].str(), it["slug"].str(), it["signer"].str()) }
                .associateBy { it.file }
            return files.map { f ->
                val m = entries[f.name]
                    ?: error("fixture '${f.name}' not in golden/manifest.json — run tools/dump_golden.py")
                arrayOf<Any?>(Fixture(f, m.slug, m.signer))
            }
        }
    }
}
