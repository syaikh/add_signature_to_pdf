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

    /** Android's filesystem name limit is 255 UTF-8 bytes, not characters. */
    private const val MAX_FILENAME_BYTES = 255
    private const val SIGNED_SUFFIX = "_signed.pdf"

    /** `<name>.pdf` → `<safe name>_signed.pdf` (web `process_signing_request`). */
    fun signedFileName(displayName: String?): String {
        val safe = sanitizeFilename(displayName)
        val name = secureFilenameForDownload(safe.replace(".pdf", "") + "_signed.pdf")
        if (utf8Length(name) <= MAX_FILENAME_BYTES) return name
        // Keep `_signed.pdf`; only clamp names that would exceed the fs limit.
        if (name.endsWith(SIGNED_SUFFIX)) {
            val stem = name.removeSuffix(SIGNED_SUFFIX)
            val budget = MAX_FILENAME_BYTES - utf8Length(SIGNED_SUFFIX)
            val clamped = truncateUtf8(stem, budget).trimEnd(' ', '.')
            return clamped.ifEmpty { "document" } + SIGNED_SUFFIX
        }
        return clampWithExtension(name)
    }

    /**
     * Deduplicates batch output names case-insensitively (`Foo_signed.pdf`,
     * `foo_signed_2.pdf`, …) and records the chosen name in [usedLowercase].
     * Prevents ZIP entry collisions on case-insensitive extractors, and
     * keeps the `_N` suffix/ext within Android's 255-byte filename limit.
     */
    fun uniqueFileName(preferred: String, usedLowercase: MutableSet<String>): String {
        val base = clampWithExtension(preferred)
        var candidate = base
        var n = 2
        while (!usedLowercase.add(candidate.lowercase(Locale.US))) {
            val dot = base.lastIndexOf('.')
            val stem = if (dot > 0) base.substring(0, dot) else base
            val ext = if (dot > 0) base.substring(dot) else ""
            val suffix = "_$n"
            val stemBudget = MAX_FILENAME_BYTES - utf8Length(suffix) - utf8Length(ext)
            val clampedStem = truncateUtf8(stem, maxOf(1, stemBudget)).trimEnd(' ', '.')
            candidate = (clampedStem.ifEmpty { "document" }) + suffix + ext
            n++
        }
        return candidate
    }

    private fun utf8Length(value: String): Int = value.toByteArray(Charsets.UTF_8).size

    private fun truncateUtf8(value: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        if (utf8Length(value) <= maxBytes) return value
        val sb = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            val piece = String(Character.toChars(cp))
            val len = utf8Length(piece)
            if (bytes + len > maxBytes) break
            sb.append(piece)
            bytes += len
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    private fun clampWithExtension(name: String): String {
        if (utf8Length(name) <= MAX_FILENAME_BYTES) return name
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0) name.substring(dot) else ""
        val extLen = utf8Length(ext)
        if (extLen >= MAX_FILENAME_BYTES) return truncateUtf8(name, MAX_FILENAME_BYTES)
        val stem = if (dot > 0) name.substring(0, dot) else name
        val clamped = truncateUtf8(stem, MAX_FILENAME_BYTES - extLen).trimEnd(' ', '.')
        return clamped.ifEmpty { "document" } + ext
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
        is SignException.PlaceholderRemovalFailed ->
            "Could not remove the {{SIGNATURE}} placeholder from this PDF."
        is SignException.EngineFailure ->
            "Signing failed. ${e.cause?.message?.takeIf { it.isNotBlank() } ?: "Unknown error."}"
        else -> "Signing failed: ${e.message ?: e.javaClass.simpleName}"
    }
}
