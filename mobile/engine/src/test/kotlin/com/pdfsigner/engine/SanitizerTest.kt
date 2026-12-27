package com.pdfsigner.engine

import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSString
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Security review S4: signing output must not carry active content from the
 * untrusted input (JavaScript actions, /OpenAction, automatic actions /AA),
 * while benign link actions are preserved and signing still works.
 */
class SanitizerTest {

    private val signature = SignatureImage.fromArgbPixels(
        IntArray(40 * 20) { i -> if (i % 40 in 5..35) 0xFF0000FF.toInt() else 0xFFFFFFFF.toInt() },
        width = 40,
        height = 20,
    )

    private val jsName = COSName.getPDFName("JavaScript")
    private val aaName = COSName.getPDFName("AA")
    private val openActionName = COSName.getPDFName("OpenAction")
    private val namesName = COSName.getPDFName("Names")
    private val acroFormName = COSName.getPDFName("AcroForm")
    private val fieldsName = COSName.getPDFName("Fields")
    private val aName = COSName.getPDFName("A")
    private val sName = COSName.getPDFName("S")

    private fun jsAction(message: String): COSDictionary {
        val action = PDActionJavaScript(message).cosObject
        action.setItem(sName, COSName.getPDFName("JavaScript"))
        return action
    }

    private fun pdfWithActiveContent(withPlaceholder: Boolean): ByteArray {
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            if (withPlaceholder) {
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    cs.newLineAtOffset(72f, 700f)
                    cs.showText("{{SIGNATURE}}")
                    cs.endText()
                }
            }

            val catalog = doc.documentCatalog.cosObject

            // Document-level JavaScript open action + automatic actions.
            catalog.setItem(openActionName, jsAction("app.alert('open');"))
            val catalogAA = COSDictionary()
            catalogAA.setItem(COSName.getPDFName("WC"), jsAction("app.alert('wc');"))
            catalog.setItem(aaName, catalogAA)

            // Catalog /Names /JavaScript name tree.
            val jsTree = COSDictionary()
            val nameArray = COSArray()
            nameArray.add(COSString("init"))
            nameArray.add(jsAction("app.alert('names');"))
            jsTree.setItem(namesName, nameArray)
            val names = COSDictionary()
            names.setItem(jsName, jsTree)
            catalog.setItem(namesName, names)

            // Page-level automatic actions.
            val pageAA = COSDictionary()
            pageAA.setItem(COSName.getPDFName("O"), jsAction("app.alert('page');"))
            page.cosObject.setItem(aaName, pageAA)

            // Annotations: one JavaScript link, one benign URI link.
            val jsLink = PDAnnotationLink().apply {
                rectangle = PDRectangle(10f, 10f, 50f, 20f)
                action = PDActionJavaScript("app.alert('link');")
                cosObject.setItem(aaName, COSDictionary().apply {
                    setItem(COSName.getPDFName("E"), jsAction("app.alert('link-aa');"))
                })
            }
            val uriLink = PDAnnotationLink().apply {
                rectangle = PDRectangle(10f, 40f, 50f, 50f)
                action = PDActionURI().apply { uri = "https://example.com/" }
            }
            page.annotations.add(jsLink)
            page.annotations.add(uriLink)

            // Form field with JavaScript keystroke + action.
            val field = COSDictionary()
            field.setItem(COSName.getPDFName("T"), COSString("field"))
            field.setItem(aName, jsAction("app.alert('field-a');"))
            field.setItem(aaName, COSDictionary().apply {
                setItem(COSName.getPDFName("K"), jsAction("app.alert('field-aa');"))
            })
            val fields = COSArray()
            fields.add(field)
            val acroForm = COSDictionary()
            acroForm.setItem(fieldsName, fields)
            catalog.setItem(acroFormName, acroForm)

            val out = ByteArrayOutputStream()
            doc.save(out)
            return out.toByteArray()
        }
    }

    @Test
    fun stripsActiveContentButKeepsBenignLinks() {
        val input = pdfWithActiveContent(withPlaceholder = true)
        val result = Pipeline.processPdf(input, "Alice", signature)
        assertEquals(1, result.pages.size)
        assertEquals(1, result.pages[0].decisions.size)

        val raw = result.outputPdf.toString(Charsets.ISO_8859_1)
        assertFalse("JavaScript payload leaked", raw.contains("app.alert"))

        Loader.loadPDF(result.outputPdf).use { doc ->
            val catalog = doc.documentCatalog.cosObject
            assertNull("OpenAction", catalog.getDictionaryObject(openActionName))
            assertNull("catalog AA", catalog.getDictionaryObject(aaName))
            val names = catalog.getDictionaryObject(namesName) as? COSDictionary
            assertTrue("Names/JavaScript", names?.getDictionaryObject(jsName) == null)

            val page = doc.getPage(0).cosObject
            assertNull("page AA", page.getDictionaryObject(aaName))

            val annots = doc.getPage(0).annotations
            assertEquals(2, annots.size)
            val jsAnnot = annots.first { it.cosObject.getDictionaryObject(aName) == null }
            assertNull("JS link action", jsAnnot.cosObject.getDictionaryObject(aName))
            assertNull("JS link AA", jsAnnot.cosObject.getDictionaryObject(aaName))
            val uriAnnot = annots.first { it.cosObject.getDictionaryObject(aName) != null }
            val uriAction = uriAnnot.cosObject.getDictionaryObject(aName) as COSDictionary
            assertEquals("URI", (uriAction.getDictionaryObject(sName) as COSName).name)

            val acroForm = catalog.getDictionaryObject(acroFormName) as COSDictionary
            val fields = acroForm.getDictionaryObject(fieldsName) as COSArray
            val field = fields.getObject(0) as COSDictionary
            assertNull("field A", field.getDictionaryObject(aName))
            assertNull("field AA", field.getDictionaryObject(aaName))
        }

        // Placeholder removal / signing still works.
        val text = org.apache.pdfbox.text.PDFTextStripper().getText(
            Loader.loadPDF(result.outputPdf).use { it },
        )
        assertFalse(text.contains("SIGNATURE"))
    }

    @Test
    fun sanitizesDocumentsWithoutPlaceholdersToo() {
        val input = pdfWithActiveContent(withPlaceholder = false)
        val result = Pipeline.processPdf(input, "Alice", signature)
        assertTrue(result.pages.isEmpty())
        val raw = result.outputPdf.toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("app.alert"))
        Loader.loadPDF(result.outputPdf).use { doc ->
            val catalog = doc.documentCatalog.cosObject
            assertNotNull(catalog)
            assertNull(catalog.getDictionaryObject(openActionName))
            assertNull(catalog.getDictionaryObject(aaName))
        }
    }
}
