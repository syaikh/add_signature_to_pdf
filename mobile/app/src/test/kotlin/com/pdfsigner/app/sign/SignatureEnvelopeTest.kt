package com.pdfsigner.app.sign

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SignatureEnvelopeTest {

    @Test
    fun roundTripPreservesIvAndCiphertext() {
        val iv = ByteArray(12) { it.toByte() }
        val ciphertext = ByteArray(40) { (it * 3).toByte() }
        val encoded = SignatureEnvelope.encode(iv, ciphertext)
        val (decodedIv, decodedCiphertext) = SignatureEnvelope.decode(encoded)
        assertArrayEquals(iv, decodedIv)
        assertArrayEquals(ciphertext, decodedCiphertext)
    }

    @Test
    fun rejectsTruncatedOrWrongVersionPayloads() {
        assertThrows(IllegalArgumentException::class.java) {
            SignatureEnvelope.decode(byteArrayOf())
        }
        val iv = ByteArray(12) { 1 }
        val valid = SignatureEnvelope.encode(iv, byteArrayOf(1, 2, 3))
        assertThrows(IllegalArgumentException::class.java) {
            SignatureEnvelope.decode(valid.copyOf(5))
        }
        val badVersion = valid.copyOf().also { it[0] = 9 }
        assertThrows(IllegalArgumentException::class.java) {
            SignatureEnvelope.decode(badVersion)
        }
    }

    @Test
    fun rejectsInvalidIvLengthsAndEmptyCiphertext() {
        assertThrows(IllegalArgumentException::class.java) {
            SignatureEnvelope.encode(ByteArray(4), byteArrayOf(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SignatureEnvelope.encode(ByteArray(12), ByteArray(0))
        }
        // Header claims an IV length outside the accepted range.
        val bogus = byteArrayOf(1, 3, 0, 0, 0, 1)
        assertThrows(IllegalArgumentException::class.java) {
            SignatureEnvelope.decode(bogus)
        }
    }
}
