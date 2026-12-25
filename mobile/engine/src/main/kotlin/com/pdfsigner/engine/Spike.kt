package com.pdfsigner.engine

import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.common.PDStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import org.apache.pdfbox.Loader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * M1 de-risk spike: proves the full on-device signing pipeline works with
 * PDFBox on Android (no java.awt / javax.imageio anywhere):
 *
 *  1. load + extract placeholder text positions
 *  2. content-stream surgery removing `{{SIGNATURE}}` (PDFBox has no redaction
 *     API in any version — see ContentSurgery)
 *  3. white-fill the region (PyMuPDF redaction-fill parity)
 *  4. embed the signature as raw-pixel XObject + alpha SMask (AWT-free)
 *  5. save, reload, verify the placeholder is gone
 *
 * Temporary scaffolding — replaced by the real engine port in M2.
 */
object Spike {

    const val PLACEHOLDER = "{{SIGNATURE}}"

    /**
     * Raw-pixel signature image. rgb = width*height*3 (row-major RGB),
     * alpha = width*height (255 = opaque). Passed in raw so that PNG/JPEG
     * decoding stays outside the engine (Bitmap on Android, BufferedImage in
     * JVM tests) — PDFBox's decode paths require javax.imageio.
     */
    data class SignatureImage(
        val width: Int,
        val height: Int,
        val rgb: ByteArray,
        val alpha: ByteArray? = null,
    )

    /** Rect in page coordinates: x/y0/y1 are top-down (PyMuPDF convention). */
    data class Hit(val page: Int, val x0: Float, val y0: Float, val x1: Float, val y1: Float)

    data class Result(
        val log: List<String>,
        val outputPdf: ByteArray,
        val hits: List<Hit>,
    )

    private data class CharRec(
        val ch: Char,
        val x: Float,
        val w: Float,
        val top: Float,    // glyph top, top-down
        val bottom: Float, // glyph bottom, top-down
    )

    /** Minimal PDF containing the placeholder + a name line. */
    fun createSamplePdf(): ByteArray {
        val doc = PDDocument()
        val page = PDPage(PDRectangle.A4)
        doc.addPage(page)
        val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
        PDPageContentStream(doc, page).use { cs ->
            cs.beginText()
            cs.setFont(font, 14f)
            cs.newLineAtOffset(72f, 720f)
            cs.showText(PLACEHOLDER)
            cs.endText()
            cs.beginText()
            cs.setFont(font, 12f)
            cs.newLineAtOffset(72f, 660f)
            cs.showText("Dr. Jane Doe")
            cs.endText()
        }
        val out = ByteArrayOutputStream()
        doc.save(out)
        doc.close()
        return out.toByteArray()
    }

    fun run(inputPdf: ByteArray, sig: SignatureImage): Result {
        val log = mutableListOf<String>()

        Loader.loadPDF(inputPdf).use { doc ->
            log += "loaded pages=${doc.numberOfPages}"

            // --- 1. locate placeholders (top-down page coordinates) -------
            val hits = mutableListOf<Hit>()
            for (p in 1..doc.numberOfPages) {
                val chars = mutableListOf<CharRec>()
                val stripper = object : PDFTextStripper() {
                    override fun writeString(text: String, positions: List<TextPosition>) {
                        for (tp in positions) {
                            // Glyph box from font metrics (1/1000 em), matching
                            // how PyMuPDF computes span bboxes:
                            //   top    = baseline - ascent  (top-down)
                            //   bottom = baseline - descent (descent < 0)
                            val fd = tp.font?.fontDescriptor
                            val ascent = (fd?.ascent ?: 800f) / 1000f * tp.fontSize
                            val descent = (fd?.descent ?: -200f) / 1000f * tp.fontSize
                            val top = tp.y - ascent
                            val bottom = tp.y - descent
                            for (ch in tp.unicode) {
                                chars += CharRec(ch, tp.x, tp.widthDirAdj, top, bottom)
                            }
                        }
                    }
                }
                stripper.startPage = p
                stripper.endPage = p
                stripper.getText(doc)
                val all = chars.joinToString("") { it.ch.toString() }
                var from = 0
                while (true) {
                    val idx = all.indexOf(PLACEHOLDER, from)
                    if (idx < 0) break
                    val hit = chars.subList(idx, idx + PLACEHOLDER.length)
                    hits += Hit(
                        p,
                        hit.minOf { it.x }, hit.minOf { it.top },
                        hit.maxOf { it.x + it.w }, hit.maxOf { it.bottom },
                    )
                    from = idx + PLACEHOLDER.length
                }
            }
            log += "found ${hits.size} placeholder(s)"
            for (h in hits) {
                log += "  page ${h.page} rect(top-down)=[%.1f %.1f %.1f %.1f]".format(h.x0, h.y0, h.x1, h.y1)
            }
            check(hits.isNotEmpty()) { "no placeholder found" }

            // --- 2. content-stream surgery --------------------------------
            var strippedTotal = 0
            for (pageIdx in 0 until doc.numberOfPages) {
                val page = doc.getPage(pageIdx)
                val decoded = readPageContents(page) ?: continue
                val patched = ContentSurgery.strip(page, decoded)
                if (patched !== decoded) {
                    page.setContents(PDStream(doc, ByteArrayInputStream(patched)))
                    strippedTotal++
                    log += "  page ${pageIdx + 1}: ${decoded.size}B -> ${patched.size}B"
                }
            }
            log += "surgery: patched $strippedTotal page(s)"

            // --- 3+4. white fill + signature image (append stream) ---------
            for (h in hits) {
                val page = doc.getPage(h.page - 1)
                val pageH = page.mediaBox.height
                // top-down → PDF bottom-up: glyph top (y0) becomes the HIGHER pdfY
                val rx0 = h.x0
                val rx1 = h.x1
                val ryBottom = pageH - h.y1
                val ryTop = pageH - h.y0

                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    // white fill over the placeholder (PyMuPDF redact fill parity)
                    cs.setNonStrokingColor(1f, 1f, 1f)
                    cs.addRect(rx0, ryBottom, rx1 - rx0, ryTop - ryBottom)
                    cs.fill()

                    // signature image, centered on the placeholder region
                    val img = makeImageXObject(doc, sig)
                    val imgW = (rx1 - rx0) * 1.8f
                    val imgH = imgW * sig.height / sig.width
                    val cx = (rx0 + rx1) / 2f
                    val cy = (ryBottom + ryTop) / 2f
                    cs.drawImage(img, cx - imgW / 2f, cy - imgH / 2f, imgW, imgH)
                }
                log += "page ${h.page}: white fill + image drawn"
            }

            // --- 5. save + verify -----------------------------------------
            val out = ByteArrayOutputStream()
            doc.save(out)
            val saved = out.toByteArray()
            log += "saved ${saved.size} bytes"

            Loader.loadPDF(saved).use { doc2 ->
                val stripper = PDFTextStripper()
                val text = StringBuilder()
                for (p in 1..doc2.numberOfPages) {
                    stripper.startPage = p
                    stripper.endPage = p
                    text.append(stripper.getText(doc2))
                }
                val after = text.toString()
                check(!after.contains(PLACEHOLDER)) {
                    "placeholder survived surgery\nLOG:\n" + log.joinToString("\n")
                }
                log += "verification: placeholder no longer extractable"
            }

            return Result(log, saved, hits)
        }
    }

    /**
     * Decoded (decompressed) content of a page — concatenated when /Contents
     * is an array. PDPage.getContents() may return raw encoded bytes, so we
     * decode via the COS layer explicitly.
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
