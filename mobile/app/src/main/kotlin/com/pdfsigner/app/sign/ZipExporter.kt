package com.pdfsigner.app.sign

import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Pure-JVM ZIP builder for batch export (server parity: `signed_pdfs.zip`). */
object ZipExporter {

    private const val BUFFER_SIZE = 64 * 1024

    /** Writes [entries] (archive name → source file) as a DEFLATED ZIP to [out]. */
    fun writeZip(out: OutputStream, entries: List<Pair<String, File>>) {
        val zip = ZipOutputStream(BufferedOutputStream(out))
        zip.use { z ->
            val buf = ByteArray(BUFFER_SIZE)
            for ((name, file) in entries) {
                z.putNextEntry(ZipEntry(name))
                file.inputStream().use { ins ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        if (n > 0) z.write(buf, 0, n)
                    }
                }
                z.closeEntry()
            }
            z.finish()
        }
    }
}
