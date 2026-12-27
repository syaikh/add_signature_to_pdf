package com.pdfsigner.app.sign

/**
 * Framing for an encrypted signature payload: `[version][iv length][iv]
 * [ciphertext]`. Kept Android-free so the framing/validation rules are
 * covered by JVM unit tests (the Android Keystore itself is not).
 */
internal object SignatureEnvelope {

    private const val VERSION: Byte = 1
    private const val HEADER_BYTES = 2
    private const val MIN_IV_BYTES = 12
    private const val MAX_IV_BYTES = 32

    fun encode(iv: ByteArray, ciphertext: ByteArray): ByteArray {
        require(iv.size in MIN_IV_BYTES..MAX_IV_BYTES) { "invalid IV length" }
        require(ciphertext.isNotEmpty()) { "empty ciphertext" }
        val out = ByteArray(HEADER_BYTES + iv.size + ciphertext.size)
        out[0] = VERSION
        out[1] = iv.size.toByte()
        iv.copyInto(out, HEADER_BYTES)
        ciphertext.copyInto(out, HEADER_BYTES + iv.size)
        return out
    }

    /** Returns `iv to ciphertext`; throws [IllegalArgumentException] on bad input. */
    fun decode(payload: ByteArray): Pair<ByteArray, ByteArray> {
        require(payload.size > HEADER_BYTES) { "truncated payload" }
        require(payload[0] == VERSION) { "unsupported version" }
        val ivLen = payload[1].toInt() and 0xFF
        require(ivLen in MIN_IV_BYTES..MAX_IV_BYTES) { "invalid IV length" }
        val bodyStart = HEADER_BYTES + ivLen
        require(payload.size > bodyStart) { "truncated payload" }
        return payload.copyOfRange(HEADER_BYTES, bodyStart) to
            payload.copyOfRange(bodyStart, payload.size)
    }
}
