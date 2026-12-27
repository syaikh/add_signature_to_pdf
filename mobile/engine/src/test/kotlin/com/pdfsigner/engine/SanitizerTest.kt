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
        val text = Loader.loadPDF(result.outputPdf).use { doc ->
            org.apache.pdfbox.text.PDFTextStripper().getText(doc)
        }
        assertFalse(text.contains("SIGNATURE"))
    }

    @Test(timeout = 5000)
    fun stripsExpandedActiveContentAndSurvivesFieldCycles() {
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            val catalog = doc.documentCatalog.cosObject
            val subtypeName = COSName.getPDFName("Subtype")
            val embeddedName = COSName.getPDFName("EmbeddedFiles")
            val xfaName = COSName.getPDFName("XFA")
            val outlinesName = COSName.getPDFName("Outlines")
            val firstName = COSName.getPDFName("First")
            val nextName = COSName.getPDFName("Next")
            val annotsName = COSName.getPDFName("Annots")

            fun action(kind: String) = COSDictionary().apply {
                setItem(sName, COSName.getPDFName(kind))
            }
            val launch = action("Launch")
            val submit = action("SubmitForm")
            val uri = action("URI")

            // Catalog name trees: JavaScript + EmbeddedFiles.
            val names = COSDictionary()
            names.setItem(jsName, COSDictionary())
            names.setItem(embeddedName, COSDictionary())
            catalog.setItem(namesName, names)

            // AcroForm XFA + cyclic field /Kids with an active action.
            val field = COSDictionary()
            val kids = COSArray()
            kids.add(field)
            kids.add(field)
            field.setItem(COSName.getPDFName("Kids"), kids)
            field.setItem(aName, launch)
            field.setItem(aaName, COSDictionary())
            val fields = COSArray()
            fields.add(field)
            val acroForm = COSDictionary()
            acroForm.setItem(xfaName, COSString("xfa-data"))
            acroForm.setItem(fieldsName, fields)
            catalog.setItem(acroFormName, acroForm)

            // Outlines with Launch + SubmitForm actions and AA.
            val child = COSDictionary().apply {
                setItem(aName, submit)
                setItem(aaName, COSDictionary())
            }
            val first = COSDictionary().apply {
                setItem(aName, launch)
                setItem(aaName, COSDictionary())
                setItem(nextName, child)
            }
            val outlines = COSDictionary().apply { setItem(firstName, first) }
            catalog.setItem(outlinesName, outlines)

            // Annotations: RichMedia removed, Launch/SubmitForm stripped,
            // benign URI link preserved.
            val richMedia = COSDictionary().apply {
                setItem(subtypeName, COSName.getPDFName("RichMedia"))
            }
            val launchLink = COSDictionary().apply {
                setItem(subtypeName, COSName.getPDFName("Link"))
                setItem(aName, launch)
            }
            val submitLink = COSDictionary().apply {
                setItem(subtypeName, COSName.getPDFName("Link"))
                setItem(aName, submit)
            }
            val uriLink = COSDictionary().apply {
                setItem(subtypeName, COSName.getPDFName("Link"))
                setItem(aName, uri)
            }
            val annots = COSArray()
            annots.add(richMedia)
            annots.add(launchLink)
            annots.add(submitLink)
            annots.add(uriLink)
            page.cosObject.setItem(annotsName, annots)

            Sanitizer.stripActiveContent(doc)

            val strippedNames = catalog.getDictionaryObject(namesName) as COSDictionary
            assertNull("Names/JavaScript", strippedNames.getDictionaryObject(jsName))
            assertNull("Names/EmbeddedFiles", strippedNames.getDictionaryObject(embeddedName))
            val strippedAcro = catalog.getDictionaryObject(acroFormName) as COSDictionary
            assertNull("AcroForm/XFA", strippedAcro.getDictionaryObject(xfaName))
            assertNull("field A", field.getDictionaryObject(aName))
            assertNull("field AA", field.getDictionaryObject(aaName))
            assertNull("outline first A", first.getDictionaryObject(aName))
            assertNull("outline first AA", first.getDictionaryObject(aaName))
            assertNull("outline child A", child.getDictionaryObject(aName))
            assertNull("outline child AA", child.getDictionaryObject(aaName))

            val remainingAnnots = page.cosObject.getDictionaryObject(annotsName) as COSArray
            assertEquals("RichMedia annotation removed", 3, remainingAnnots.size())
            assertNull("launch link A", launchLink.getDictionaryObject(aName))
            assertNull("submit link A", submitLink.getDictionaryObject(aName))
            val keptAction = uriLink.getDictionaryObject(aName) as COSDictionary
            assertEquals("URI", (keptAction.getDictionaryObject(sName) as COSName).name)
        }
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
