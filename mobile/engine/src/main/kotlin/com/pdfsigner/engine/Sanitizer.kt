package com.pdfsigner.engine

import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Removes active content from an untrusted input PDF before it is re-saved.
 *
 * Document `/OpenAction`, automatic-action dictionaries (`/AA`) on the
 * catalog, pages, annotations and form fields, the catalog `/Names`
 * `/JavaScript` and `/EmbeddedFiles` name trees, XFA forms, RichMedia
 * annotations, and any annotation/field/outline action other than benign
 * `/GoTo` and `/URI` actions (including `/Next` chains) are removed.
 *
 * PDFBox has no sanitizer API, so this operates on the COS dictionaries
 * directly. Only called on the signing path — preview analysis never saves.
 * Recursion guards against cyclic/duplicated dictionaries: field `/Kids`
 * cycles and repeated references must not cause exponential traversal.
 */
internal object Sanitizer {

    private val OPEN_ACTION = COSName.getPDFName("OpenAction")
    private val AA = COSName.getPDFName("AA")
    private val NAMES = COSName.getPDFName("Names")
    private val JAVA_SCRIPT = COSName.getPDFName("JavaScript")
    private val EMBEDDED_FILES = COSName.getPDFName("EmbeddedFiles")
    private val A = COSName.getPDFName("A")
    private val S = COSName.getPDFName("S")
    private val NEXT = COSName.getPDFName("Next")
    private val ANNOTS = COSName.getPDFName("Annots")
    private val ACRO_FORM = COSName.getPDFName("AcroForm")
    private val FIELDS = COSName.getPDFName("Fields")
    private val KIDS = COSName.getPDFName("Kids")
    private val XFA = COSName.getPDFName("XFA")
    private val OUTLINES = COSName.getPDFName("Outlines")
    private val FIRST = COSName.getPDFName("First")
    private val SUBTYPE = COSName.getPDFName("Subtype")
    private val RICH_MEDIA = "RichMedia"
    private val SAFE_ACTIONS = setOf("GoTo", "URI")

    fun stripActiveContent(doc: PDDocument) {
        val catalog = doc.documentCatalog.cosObject
        catalog.removeItem(OPEN_ACTION)
        catalog.removeItem(AA)
        val names = catalog.getDictionaryObject(NAMES) as? COSDictionary
        names?.removeItem(JAVA_SCRIPT)
        names?.removeItem(EMBEDDED_FILES)
        stripOutlines(catalog.getDictionaryObject(OUTLINES))

        for (i in 0 until doc.numberOfPages) {
            val page = doc.getPage(i).cosObject
            page.removeItem(AA)
            stripAnnotations(page)
        }

        val acroForm = catalog.getDictionaryObject(ACRO_FORM) as? COSDictionary
        acroForm?.removeItem(XFA)
        acroForm?.getDictionaryObject(FIELDS)?.let { stripFields(it) }
    }

    private fun stripAnnotations(page: COSDictionary) {
        val annots = page.getDictionaryObject(ANNOTS) as? COSArray ?: return
        for (i in annots.size() - 1 downTo 0) {
            val annot = annots.getObject(i) as? COSDictionary ?: continue
            val subtype = (annot.getDictionaryObject(SUBTYPE) as? COSName)?.name
            if (subtype == RICH_MEDIA) {
                annots.remove(i)
                continue
            }
            stripActions(annot)
        }
    }

    private fun stripActions(dict: COSDictionary) {
        dict.removeItem(AA)
        if (!actionIsSafe(dict.getDictionaryObject(A), identitySet())) {
            dict.removeItem(A)
        }
    }

    private fun stripOutlines(base: COSBase?) {
        val outlines = base as? COSDictionary ?: return
        val seen = identitySet<COSDictionary>()
        val stack = ArrayDeque<COSBase>()
        stripActions(outlines)
        outlines.getDictionaryObject(FIRST)?.let { stack.addLast(it) }
        while (stack.isNotEmpty()) {
            var cur: COSBase? = stack.removeLast()
            while (cur != null) {
                when (cur) {
                    is COSArray -> {
                        for (i in 0 until cur.size()) {
                            cur.getObject(i)?.let { stack.addLast(it) }
                        }
                        break
                    }
                    is COSDictionary -> {
                        if (!seen.add(cur)) break
                        stripActions(cur)
                        cur.getDictionaryObject(FIRST)?.let { stack.addLast(it) }
                        cur = cur.getDictionaryObject(NEXT)
                    }
                    else -> break
                }
            }
        }
    }

    /** Iterative traversal of field /Kids trees; identity set stops cycles. */
    private fun stripFields(base: COSBase?) {
        val seen = identitySet<COSDictionary>()
        val stack = ArrayDeque<COSBase>()
        base?.let { stack.addLast(it) }
        while (stack.isNotEmpty()) {
            when (val node = stack.removeLast()) {
                is COSDictionary -> {
                    if (!seen.add(node)) continue
                    stripActions(node)
                    node.getDictionaryObject(KIDS)?.let { stack.addLast(it) }
                }
                is COSArray -> for (i in 0 until node.size()) {
                    node.getObject(i)?.let { stack.addLast(it) }
                }
            }
        }
    }

    /**
     * True when [base] is null, or every action reachable through it (arrays
     * and `/Next` chains included) is a benign `/GoTo` or `/URI` action.
     * Unknown/typeless actions fail closed and are removed.
     */
    private fun actionIsSafe(
        base: COSBase?,
        seen: MutableSet<COSDictionary>,
    ): Boolean = when (base) {
        null -> true
        is COSDictionary -> {
            if (!seen.add(base)) {
                true
            } else {
                val subtype = (base.getDictionaryObject(S) as? COSName)?.name
                subtype in SAFE_ACTIONS && actionIsSafe(base.getDictionaryObject(NEXT), seen)
            }
        }
        is COSArray -> (0 until base.size()).all {
            actionIsSafe(base.getObject(it), seen)
        }
        else -> false
    }

    private fun <T> identitySet(): MutableSet<T> =
        Collections.newSetFromMap(IdentityHashMap())
}
