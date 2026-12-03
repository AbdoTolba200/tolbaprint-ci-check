package com.mtolba.printerhubpro.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Injectable crypto provider behind [CredentialVault] (S-1, spec §22).
 *
 * The runtime provider is [AndroidKeystoreCipher] (AndroidKeyStore AES-256-GCM);
 * tests inject a pure-JVM software cipher instead of depending on a hardware
 * keystore. Implementations MUST return the canonical stored format
 * `[CredentialVault.FORMAT_PREFIX]base64(iv || ciphertext)` from [encrypt] and
 * accept exactly that format in [decrypt].
 */
interface CredentialCipher {
    fun encrypt(plain: String): String
    fun decrypt(stored: String): String

    /** Honest answer to "is the key material hardware-backed?" — false on any doubt. */
    fun isHardwareSecure(): Boolean
}

/**
 * S-1 (spec §22): AndroidKeyStore-backed vault for printer credentials
 * (PrinterDevice.authPassword).
 *
 * Stored format: `enc:v1:<base64(iv || ciphertext)>` — AES-256-GCM under the
 * non-exportable Keystore key alias [KEYSTORE_KEY_ALIAS]. Values without that
 * prefix are treated as legacy plaintext and keep working unchanged (they are
 * re-encrypted by the repository on the next save).
 *
 * Honest failure policy — never crash, never silently lose data:
 *  - If the KeyStore provider is unavailable (some emulators, Robolectric, OEM
 *    breakage) [create] falls back to a plaintext pass-through cipher and logs a
 *    warning; [isHardwareSecure] then reports false so callers/UI can be honest
 *    about the protection level.
 *  - If encryption fails mid-flight (key invalidated, device credential reset),
 *    [encrypt] returns the plaintext unchanged rather than storing an
 *    undecryptable ciphertext or throwing.
 *  - If decryption fails (ciphertext from another device after backup/restore),
 *    [decrypt] returns "" — the credential is genuinely unusable at that point;
 *    a warning is logged instead of crashing or returning garbage.
 * The plaintext is NEVER logged.
 */
class CredentialVault private constructor(private val primary: CredentialCipher) {

    /** True only when credentials are protected by hardware-backed key material. */
    val isHardwareSecure: Boolean
        get() = runCatching { primary.isHardwareSecure() }.getOrDefault(false)

    private val plaintextFallbacks = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * Spec 22.1 bullet 4: how many times [encrypt] had to keep a credential as plaintext because encryption failed.
     * Zero means every credential written by this vault is encrypted. The UI can warn when it is not zero.
     */
    val plaintextFallbackCount: Int get() = plaintextFallbacks.get()

    /** True when the stored value already carries the encrypted-format prefix. */
    fun isEncrypted(stored: String): Boolean = stored.startsWith(FORMAT_PREFIX)

    /**
     * Encrypts a plaintext credential into the stored format. Empty input stays
     * empty; a value already in stored format is returned untouched (never
     * double-encrypted).
     */
    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        if (isEncrypted(plain)) return plain
        return try {
            primary.encrypt(plain)
        } catch (error: Exception) {
            Log.w(
                TAG,
                "Credential encryption unavailable (${error.javaClass.simpleName}); " +
                    "storing credential as plaintext to avoid losing it"
            )
            plaintextFallbacks.incrementAndGet()
            plain
        }
    }

    /**
     * Recovers a plaintext credential from a stored value. Legacy plaintext
     * values (no prefix) pass through unchanged so old database rows keep
     * working until their next save re-encrypts them.
     */
    fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!isEncrypted(stored)) return stored
        return try {
            primary.decrypt(stored)
        } catch (error: Exception) {
            Log.w(
                TAG,
                "Credential decryption failed (${error.javaClass.simpleName}); " +
                    "returning an empty credential instead of crashing"
            )
            ""
        }
    }

    companion object {
        private const val TAG = "CredentialVault"

        /** Prefix marking a credential encrypted by this vault (format version 1). */
        const val FORMAT_PREFIX = "enc:v1:"

        /** Non-exportable AndroidKeyStore alias for the printer-credential key. */
        const val KEYSTORE_KEY_ALIAS = "tolbaprint_printer_creds"

        /**
         * Runtime vault backed by AndroidKeyStore. When the provider is
         * unavailable the vault degrades to the documented plaintext fallback.
         */
        fun create(): CredentialVault = CredentialVault(AndroidKeystoreCipher(KEYSTORE_KEY_ALIAS))

        /** Injection seam for tests: wraps an arbitrary [CredentialCipher]. */
        fun forCipher(cipher: CredentialCipher): CredentialVault = CredentialVault(cipher)
    }
}

/**
 * AndroidKeyStore AES-256-GCM provider. The key is generated on first use and
 * never leaves the keystore; the GCM IV is generated fresh per encryption and
 * stored in front of the ciphertext.
 */
class AndroidKeystoreCipher(private val keyAlias: String) : CredentialCipher {

    // Lazy: touching the KeyStore provider is deferred until the first real
    // crypto operation, so constructing this class is always safe.
    private val key: SecretKey by lazy { obtainOrCreateKey() }

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val payload = iv + ciphertext
        return CredentialVault.FORMAT_PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String {
        val payload = Base64.decode(stored.removePrefix(CredentialVault.FORMAT_PREFIX), Base64.NO_WRAP)
        if (payload.size <= IV_LENGTH_BYTES) {
            throw IllegalArgumentException("Stored credential payload is too short")
        }
        val iv = payload.copyOfRange(0, IV_LENGTH_BYTES)
        val ciphertext = payload.copyOfRange(IV_LENGTH_BYTES, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    @Suppress("DEPRECATION") // isInsideSecureHardware is the only API that works below API 31.
    override fun isHardwareSecure(): Boolean {
        return runCatching {
            val factory = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE_PROVIDER)
            val keyInfo = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
            keyInfo.isInsideSecureHardware
        }.getOrDefault(false)
    }

    private fun obtainOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
    }
}
