package com.pdfsigner.engine

/**
 * Typed failures from [Pipeline.processPdf] (post-M2 review S1).
 *
 * The engine treats its input as untrusted: the app maps each subtype to a
 * user-facing message instead of swallowing raw PDFBox exceptions. Sealed so
 * a `when` over failures stays exhaustive when new cases are added.
 */
sealed class SignException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

    /** Input does not start with the `%PDF-` header (server parity). */
    class NotAPdf : SignException("Not a PDF file")

    /** Input exceeds [SignLimits.maxInputBytes] before any parsing. */
    class TooLarge(val bytes: Long, val limitBytes: Long) :
        SignException("PDF is too large")

    /** Document has more pages than [SignLimits.maxPages]. */
    class TooManyPages(val pages: Int, val limitPages: Int) :
        SignException("PDF has too many pages")

    /** Signer name exceeds [SignLimits.maxSignerNameChars]. */
    class InvalidSignerName(val length: Int, val limit: Int) :
        SignException("Signer name is too long")

    /** PDFBox could not parse the document (damaged/encrypted/not PDF). */
    class Corrupt(cause: Throwable) : SignException("Could not read PDF", cause)

    /** Placeholder text survived content-stream surgery (fail closed). */
    class PlaceholderRemovalFailed : SignException("Could not remove placeholder")

    /** Unexpected failure while processing a readable document. */
    class EngineFailure(cause: Throwable) :
        SignException("Failed to process PDF", cause)
}

/**
 * Input caps applied before any page work (post-M2 review S2).
 *
 * Defaults mirror the web server: 50 MB upload limit and 200-char signer
 * name (`web/security.py`). The page cap protects mobile memory — PDFBox
 * loads the whole document into the heap.
 */
data class SignLimits(
    val maxInputBytes: Long = 50L * 1024 * 1024,
    val maxPages: Int = 200,
    val maxSignerNameChars: Int = 200,
) {
    companion object {
        val DEFAULT = SignLimits()
    }
}
