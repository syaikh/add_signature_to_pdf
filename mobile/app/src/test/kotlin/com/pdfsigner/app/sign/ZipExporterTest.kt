package com.pdfsigner.app.sign

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

/** Batch ZIP export: streamed entries, names and contents round-trip. */
class ZipExporterTest {

    @Test
    fun zipContainsNamedEntriesWithExactBytes() {
        val dir = File(System.getProperty("java.io.tmpdir"), "zip-test-${System.nanoTime()}")
        dir.mkdirs()
        try {
            val a = File(dir, "a.pdf").apply { writeBytes(ByteArray(200_000) { it.toByte() }) }
            val b = File(dir, "b.pdf").apply { writeText("%PDF-1.4 small") }

            val out = ByteArrayOutputStream()
            ZipExporter.writeZip(out, listOf("a_signed.pdf" to a, "b_signed.pdf" to b))

            val seen = linkedMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    assertTrue("duplicate entry ${entry.name}", seen.put(entry.name, zip.readAllBytes()) == null)
                    zip.closeEntry()
                }
            }
            assertEquals(listOf("a_signed.pdf", "b_signed.pdf"), seen.keys.toList())
            assertArrayEquals(a.readBytes(), seen["a_signed.pdf"])
            assertArrayEquals(b.readBytes(), seen["b_signed.pdf"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun emptyEntryListProducesValidEmptyZip() {
        val out = ByteArrayOutputStream()
        ZipExporter.writeZip(out, emptyList())
        val bytes = out.toByteArray()
        assertTrue(bytes.size >= 22)
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            assertEquals(null, zip.nextEntry)
        }
    }

    @Test
    fun unicodeEntryNamesSurviveRoundTrip() {
        val dir = File(System.getProperty("java.io.tmpdir"), "zip-test-${System.nanoTime()}")
        dir.mkdirs()
        try {
            val f = File(dir, "src.pdf").apply { writeText("data") }
            val out = ByteArrayOutputStream()
            ZipExporter.writeZip(out, listOf("Surat Tanda Tangan_signed.pdf" to f))
            ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
                val entry = zip.nextEntry
                assertEquals("Surat Tanda Tangan_signed.pdf", entry.name)
                assertEquals("data", zip.readAllBytes().decodeToString())
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
