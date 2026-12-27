package com.pdfsigner.app.sign

import android.content.ContentResolver
import android.net.Uri
import com.pdfsigner.engine.SignException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Streamed reads with a hard byte cap, shared by signing and preview. */
internal object DocumentIo {

    fun readBytesCapped(resolver: ContentResolver, uri: Uri, maxBytes: Long): ByteArray {
        val input = resolver.openInputStream(uri) ?: throw IOException("Could not open the PDF.")
        input.use { ins ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            var zeroReads = 0
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                if (n == 0) {
                    if (++zeroReads > 8) throw IOException("Could not read the PDF.")
                    continue
                }
                zeroReads = 0
                total += n
                if (total > maxBytes) throw SignException.TooLarge(total, maxBytes)
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    /**
     * Streams [uri] into [dest] with a hard byte cap (no heap copy of the
     * PDF). Returns the number of bytes written; [dest] is left for the
     * caller to clean up on error.
     */
    fun copyUriToFileCapped(
        resolver: ContentResolver,
        uri: Uri,
        maxBytes: Long,
        dest: File,
    ): Long {
        val input = resolver.openInputStream(uri) ?: throw IOException("Could not open the PDF.")
        input.use { ins ->
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                var zeroReads = 0
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    if (n == 0) {
                        if (++zeroReads > 8) throw IOException("Could not read the PDF.")
                        continue
                    }
                    zeroReads = 0
                    total += n
                    if (total > maxBytes) throw SignException.TooLarge(total, maxBytes)
                    out.write(buf, 0, n)
                }
                return total
            }
        }
    }

    /** Server parity: exact `%PDF-` prefix required (no leading junk). */
    fun hasPdfHeader(resolver: ContentResolver, uri: Uri): Boolean =
        resolver.openInputStream(uri)?.use { ins ->
            val head = ByteArray(5)
            var off = 0
            while (off < 5) {
                val n = ins.read(head, off, 5 - off)
                if (n < 0) break
                if (n == 0) break
                off += n
            }
            off == 5 && String(head, Charsets.US_ASCII) == "%PDF-"
        } ?: false
}
