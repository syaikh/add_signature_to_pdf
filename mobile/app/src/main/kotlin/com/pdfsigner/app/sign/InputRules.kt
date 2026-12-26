package com.pdfsigner.app.sign

import com.pdfsigner.engine.SignException
import java.util.Locale

/**
 * Pure input/output rules, mirroring `web/security.py` (`sanitize_filename`
 * + `secure_filename_for_download`) so saved files are named exactly like
 * the server's downloads. Kept Android-free so it runs in JVM unit tests.
 */
object InputRules {

    /** Mirrors server `MAX_BULK_FILES` (web/security.py). */
    const val MAX_BATCH_FILES = 20

    /** Mirrors the server bulk download filename (web/routers/bulk.py). */
    const val ZIP_FILE_NAME = "signed_pdfs.zip"

    // Python `\w` ≈ unicode letters/digits/underscore.
    private val UNSAFE_NAME = Regex("[^\\p{L}\\p{N}_.\\- ]")
    private val UNSAFE_EXT = Regex("[^\\p{L}\\p{N}_.]")

    private fun sanitizeFilename(displayName: String?): String {
        if (displayName.isNullOrEmpty()) return "document"
        val dot = displayName.lastIndexOf('.')
        val name: String
        val ext: String
        if (dot > 0) {
            name = displayName.substring(0, dot)
            ext = displayName.substring(dot)
        } else {
            name = displayName
            ext = ""
        }
        val safeName = UNSAFE_NAME.replace(name, "_").take(100)
        val safeExt = UNSAFE_EXT.replace(ext, "").take(10)
        val result = "$safeName$safeExt".trim('.', '_', ' ')
        return result.ifEmpty { "document" }
    }

    private fun secureFilenameForDownload(filename: String): String {
        val safe = UNSAFE_NAME.replace(filename, "_").take(200).trim('.', '_', ' ')
        return safe.ifEmpty { "document" }
    }

    /** `<name>.pdf` → `<safe name>_signed.pdf` (web `process_signing_request`). */
    fun signedFileName(displayName: String?): String {
        val safe = sanitizeFilename(displayName)
        return secureFilenameForDownload(safe.replace(".pdf", "") + "_signed.pdf")
    }

    /**
     * Deduplicates batch output names case-insensitively (`Foo_signed.pdf`,
     * `foo_signed_2.pdf`, …) and records the chosen name in [usedLowercase].
     * Prevents ZIP entry collisions on case-insensitive extractors.
     */
    fun uniqueFileName(preferred: String, usedLowercase: MutableSet<String>): String {
        var candidate = preferred
        var n = 2
        while (!usedLowercase.add(candidate.lowercase(Locale.US))) {
            val dot = preferred.lastIndexOf('.')
            val stem = if (dot > 0) preferred.substring(0, dot) else preferred
            val ext = if (dot > 0) preferred.substring(dot) else ""
            candidate = "${stem}_$n$ext"
            n++
        }
        return candidate
    }

    /** Same format as the web frontend's `formatSize`. */
    fun formatFileSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    /**
     * User-facing text for every engine failure. Exhaustive over
     * [SignException] so a new failure kind forces a message here.
     */
    fun describeFailure(e: Throwable): String = when (e) {
        is SignException.NotAPdf -> "That file is not a PDF."
        is SignException.TooLarge ->
            "This PDF is too large (max ${e.limitBytes / (1024 * 1024)} MB)."
        is SignException.TooManyPages ->
            "This PDF has too many pages (max ${e.limitPages})."
        is SignException.InvalidSignerName ->
            "The signer name is too long (max ${e.limit} characters)."
        is SignException.Corrupt ->
            "Could not read this PDF — it may be damaged or password-protected."
        is SignException.EngineFailure ->
            "Signing failed. ${e.cause?.message?.takeIf { it.isNotBlank() } ?: "Unknown error."}"
        else -> "Signing failed: ${e.message ?: e.javaClass.simpleName}"
    }
}
