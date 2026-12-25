package org.apache.pdfbox.text;

import com.pdfsigner.engine.ModelsKt;
import com.pdfsigner.engine.RawChar;

import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;

import java.util.ArrayList;
import java.util.List;

/**
 * Extracts glyphs in raw content-stream order — the order MuPDF's stext
 * device consumes them — bypassing PDFTextStripper's own line grouping,
 * which does not match MuPDF's pen-motion heuristic (see MuPdfGrouper).
 *
 * Written in Java because LegacyPDFStreamEngine (and its constructor) are
 * package-private: Java allows a public subclass in the same package,
 * while Kotlin's visibility checker rejects exposing a package-private
 * supertype (EXPOSED_SUPER_TYPE).
 *
 * One RawChar is emitted per unicode code point of each glyph, sharing
 * the glyph's box — MuPDF keeps ligatures as a single char
 * (FZ_STEXT_PRESERVE_LIGATURES); geometry is identical either way, and no
 * fixture contains ligatures.
 *
 * Glyph box from font metrics (1/1000 em), matching how MuPDF's stext
 * device bounds glyphs without FZ_STEXT_ACCURATE_BBOXES:
 *   top    = baseline - ascent   (top-down page coords)
 *   bottom = baseline - descent  (descent < 0, i.e. below the baseline)
 * which is the same formula PyMuPDF exposes as span/char bboxes.
 */
public class StreamOrderExtractor extends LegacyPDFStreamEngine {

    public final List<RawChar> chars = new ArrayList<>();

    @Override
    protected void processTextPosition(TextPosition tp) {
        float size = tp.getFontSize(); // text-matrix expansion — MuPDF's `size`
        PDFont font = tp.getFont();
        PDFontDescriptor fd = font != null ? font.getFontDescriptor() : null;
        float ascent = (fd != null ? fd.getAscent() : 800f) / 1000f * size;
        float descent = (fd != null ? fd.getDescent() : -200f) / 1000f * size;
        String text = tp.getUnicode();
        if (text == null || text.isEmpty()) {
            // MuPDF keeps such glyphs as `glyph == -1` (zero-width, no pen
            // advance — see MuPdfGrouper); geometry is retained either way.
            chars.add(new RawChar(ModelsKt.NO_GLYPH, tp.getX(), tp.getY(),
                    tp.getWidthDirAdj(), size, ascent, descent));
        } else {
            text.codePoints().forEach(cp -> chars.add(new RawChar(cp, tp.getX(), tp.getY(),
                    tp.getWidthDirAdj(), size, ascent, descent)));
        }
    }
}
