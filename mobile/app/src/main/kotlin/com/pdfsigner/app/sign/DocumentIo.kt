package com.pdfsigner.app.sign

import android.content.ContentResolver
import android.net.Uri
import com.pdfsigner.engine.SignException
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Streamed reads with a hard byte cap, shared by signing and preview. */
internal object DocumentIo {

    fun readBytesCapped(resolver: ContentResolver, uri: Uri, maxBytes: Long): ByteArray {
        val input = resolver.openInputStream(uri) ?: throw IOException("Could not open the PDF.")
        input.use { ins ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                if (n == 0) continue
                total += n
                if (total > maxBytes) throw SignException.TooLarge(total, maxBytes)
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    /** Server parity: exact `%PDF-` prefix required (no leading junk). */
    fun hasPdfHeader(resolver: ContentResolver, uri: Uri): Boolean =
        resolver.openInputStream(uri)?.use { ins ->
            val head = ByteArray(5)
            val n = ins.read(head)
            n == 5 && String(head, Charsets.US_ASCII) == "%PDF-"
        } ?: false
}
