package com.mtolba.printerhubpro.security

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure-JVM AES-256-GCM cipher with a software key — the test stand-in for
 * [AndroidKeystoreCipher] (AndroidKeyStore is unavailable on the JVM/Robolectric).
 * Produces exactly the vault's stored format: `enc:v1:base64(iv || ciphertext)`.
 *
 * Passing the SAME [SecretKey] to two instances makes them interoperate, which
 * is how tests verify decrypt-after-encrypt across vault boundaries.
 */
class SoftwareAesGcmCipher(secretKey: SecretKey? = null) : CredentialCipher {

    private val key: SecretKey =
        secretKey ?: KeyGenerator.getInstance("AES").apply { init(KEY_SIZE_BITS) }.generateKey()

    val softwareKey: SecretKey get() = key

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val payload = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return CredentialVault.FORMAT_PREFIX + Base64.getEncoder().encodeToString(payload)
    }

    override fun decrypt(stored: String): String {
        val payload = Base64.getDecoder().decode(stored.removePrefix(CredentialVault.FORMAT_PREFIX))
        if (payload.size <= IV_LENGTH_BYTES) {
            throw IllegalArgumentException("Stored credential payload is too short")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key,
            GCMParameterSpec(GCM_TAG_LENGTH_BITS, payload.copyOfRange(0, IV_LENGTH_BYTES))
        )
        return String(cipher.doFinal(payload.copyOfRange(IV_LENGTH_BYTES, payload.size)), Charsets.UTF_8)
    }

    override fun isHardwareSecure(): Boolean = false

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val KEY_SIZE_BITS = 256
    }
}

/** A cipher whose KeyStore was invalidated — every crypto operation throws. */
class ThrowingCipher(private val error: Exception) : CredentialCipher {
    override fun encrypt(plain: String): String = throw error
    override fun decrypt(stored: String): String = throw error
    override fun isHardwareSecure(): Boolean = false
}
