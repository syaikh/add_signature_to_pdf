package com.pdfsigner.app.sign

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persists the chosen signature image encrypted at rest so it can be reused
 * on the next launch. Uses an AES-256-GCM key held in the Android Keystore
 * (non-exportable) and stores only the base64 ciphertext envelope in private
 * SharedPreferences — the same guarantee as `EncryptedSharedPreferences`
 * without the deprecated Jetpack Security/Tink dependency.
 *
 * Corrupted or undecryptable data (e.g. restored backup without the keystore
 * key) is cleared and treated as "no saved signature".
 */
internal class SignatureStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun save(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return false
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val ciphertext = cipher.doFinal(bytes)
            val payload = SignatureEnvelope.encode(cipher.iv, ciphertext)
            prefs.edit()
                .putString(KEY_PAYLOAD, Base64.getEncoder().encodeToString(payload))
                .apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    @Synchronized
    fun load(): ByteArray? {
        val encoded = prefs.getString(KEY_PAYLOAD, null) ?: return null
        return try {
            val payload = Base64.getDecoder().decode(encoded)
            val (iv, ciphertext) = SignatureEnvelope.decode(payload)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            clear()
            null
        }
    }

    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_PAYLOAD).apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        /** Read cap for persisting an original signature image. */
        const val MAX_BYTES = 16L * 1024 * 1024

        private const val PREFS_NAME = "signature_store"
        private const val KEY_PAYLOAD = "payload"
        private const val KEY_ALIAS = "pdfsigner_signature_key"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
    }
}
