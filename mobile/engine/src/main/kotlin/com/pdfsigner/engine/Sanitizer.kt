package com.pdfsigner.engine

import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument

/**
 * Removes active content from an untrusted input PDF before it is re-saved
 * (security review S4): document `/OpenAction`, automatic-action dictionaries
 * (`/AA`) on the catalog, pages, annotations and form fields, the catalog's
 * `/Names /JavaScript` name tree, and JavaScript actions attached to
 * annotations or form fields. Benign actions (e.g. URI links) are preserved.
 *
 * PDFBox has no sanitizer API, so this operates on the COS dictionaries
 * directly. Only called on the signing path — preview analysis never saves.
 */
internal object Sanitizer {

    private val OPEN_ACTION = COSName.getPDFName("OpenAction")
    private val AA = COSName.getPDFName("AA")
    private val NAMES = COSName.getPDFName("Names")
    private val JAVA_SCRIPT = COSName.getPDFName("JavaScript")
    private val A = COSName.getPDFName("A")
    private val S = COSName.getPDFName("S")
    private val NEXT = COSName.getPDFName("Next")
    private val ANNOTS = COSName.getPDFName("Annots")
    private val ACRO_FORM = COSName.getPDFName("AcroForm")
    private val FIELDS = COSName.getPDFName("Fields")
    private val KIDS = COSName.getPDFName("Kids")
    private val JAVASCRIPT_ACTION = "JavaScript"

    fun stripActiveContent(doc: PDDocument) {
        val catalog = doc.documentCatalog.cosObject
        catalog.removeItem(OPEN_ACTION)
        catalog.removeItem(AA)
        (catalog.getDictionaryObject(NAMES) as? COSDictionary)?.removeItem(JAVA_SCRIPT)

        for (i in 0 until doc.numberOfPages) {
            val page = doc.getPage(i).cosObject
            page.removeItem(AA)
            stripAnnotations(page)
        }

        val acroForm = catalog.getDictionaryObject(ACRO_FORM) as? COSDictionary
        acroForm?.getDictionaryObject(FIELDS)?.let { stripFields(it, 0) }
    }

    private fun stripAnnotations(page: COSDictionary) {
        val annots = page.getDictionaryObject(ANNOTS) as? COSArray ?: return
        for (i in 0 until annots.size()) {
            val annot = annots.getObject(i) as? COSDictionary ?: continue
            annot.removeItem(AA)
            if (actionHasJavaScript(annot.getDictionaryObject(A))) {
                annot.removeItem(A)
            }
        }
    }

    private fun stripFields(base: COSBase?, depth: Int) {
        if (depth > 64) return
        when (base) {
            is COSDictionary -> stripFieldDictionary(base, depth)
            is COSArray -> for (i in 0 until base.size()) {
                stripFields(base.getObject(i), depth + 1)
            }
        }
    }

    private fun stripFieldDictionary(dict: COSDictionary, depth: Int) {
        dict.removeItem(AA)
        if (actionHasJavaScript(dict.getDictionaryObject(A))) {
            dict.removeItem(A)
        }
        dict.getDictionaryObject(KIDS)?.let { stripFields(it, depth + 1) }
    }

    /** True when [base] is (or chains via `/Next` to) a `/JavaScript` action. */
    private fun actionHasJavaScript(
        base: COSBase?,
        seen: MutableSet<COSDictionary> = mutableSetOf(),
    ): Boolean = when (base) {
        is COSDictionary -> {
            if (!seen.add(base)) {
                false
            } else {
                val subtype = (base.getDictionaryObject(S) as? COSName)?.name
                subtype == JAVASCRIPT_ACTION ||
                    actionHasJavaScript(base.getDictionaryObject(NEXT), seen)
            }
        }
        is COSArray -> (0 until base.size()).any {
            actionHasJavaScript(base.getObject(it), seen)
        }
        else -> false
    }
}
