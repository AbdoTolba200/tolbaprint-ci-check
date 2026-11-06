package com.mtolba.printerhubpro.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * S-1 (spec §22) tests: CredentialVault stored-format contract, legacy-plaintext
 * compatibility and the honest fallback policy (KeyStore unavailable / key
 * invalidated → plaintext with a logged warning, never a crash, never data loss).
 *
 * Robolectric is required because the vault logs through android.util.Log.
 * AndroidKeyStore itself does not exist on the JVM, which is exactly the
 * fallback scenario under test; the crypto-positive paths run against the
 * pure-JVM [SoftwareAesGcmCipher].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CredentialVaultTest {

    // ---- roundtrip + stored format ----

    @Test
    fun encryptProducesPrefixedStoredFormatAndDecryptRoundTrips() {
        val vault = CredentialVault.forCipher(SoftwareAesGcmCipher())
        val plain = "printer-admin-p@ss!"
        val stored = vault.encrypt(plain)

        assertTrue("stored value must carry the enc:v1: prefix", vault.isEncrypted(stored))
        assertTrue(
            "stored value must be base64 payload after the prefix",
            stored.startsWith("enc:v1:")
        )
        assertNotEquals("stored value must not equal the plaintext", plain, stored)
        assertEquals(plain, vault.decrypt(stored))
    }

    @Test
    fun encryptIsRandomizedPerCall() {
        val vault = CredentialVault.forCipher(SoftwareAesGcmCipher())
        val first = vault.encrypt("same-secret")
        val second = vault.encrypt("same-secret")
        assertNotEquals("GCM IV must be fresh per call", first, second)
        assertEquals("same-secret", vault.decrypt(first))
        assertEquals("same-secret", vault.decrypt(second))
    }

    @Test
    fun twoVaultsSharingAKeyInteroperate() {
        val cipher = SoftwareAesGcmCipher()
        val writer = CredentialVault.forCipher(cipher)
        val reader = CredentialVault.forCipher(SoftwareAesGcmCipher(cipher.softwareKey))
        assertEquals("round trip across vault boundaries", "shared-secret", reader.decrypt(writer.encrypt("shared-secret")))
    }

    // ---- prefix detection / legacy plaintext ----

    @Test
    fun isEncryptedDetectsPrefixOnly() {
        val vault = CredentialVault.forCipher(SoftwareAesGcmCipher())
        assertFalse("empty value is not encrypted", vault.isEncrypted(""))
        assertFalse("legacy plaintext is not encrypted", vault.isEncrypted("old-style-password"))
        assertTrue(vault.isEncrypted(vault.encrypt("x")))
    }

    @Test
    fun legacyPlaintextPassesThroughDecryptUnchanged() {
        val vault = CredentialVault.forCipher(SoftwareAesGcmCipher())
        // Old database rows hold raw plaintext without the enc:v1: prefix —
        // they must keep working (readable) until the next save re-encrypts them.
        assertEquals("legacy-value", vault.decrypt("legacy-value"))
    }

    @Test
    fun encryptNeverDoubleEncryptsAStoredValue() {
        val vault = CredentialVault.forCipher(SoftwareAesGcmCipher())
        val stored = vault.encrypt("secret")
        assertEquals("already-encrypted values pass through untouched", stored, vault.encrypt(stored))
    }

    @Test
    fun emptyCredentialStaysEmptyThroughBothDirections() {
        val vault = CredentialVault.forCipher(SoftwareAesGcmCipher())
        assertEquals("", vault.encrypt(""))
        assertEquals("", vault.decrypt(""))
    }

    // ---- honest fallback behavior ----

    @Test
    fun keyInvalidationFallsBackToPlaintextStorageInsteadOfCrashing() {
        val vault = CredentialVault.forCipher(ThrowingCipher(IllegalStateException("keystore invalidated")))
        val stored = vault.encrypt("survive-me")

        assertFalse("fallback must NOT pretend the value is encrypted", vault.isEncrypted(stored))
        assertEquals("fallback keeps the credential usable", "survive-me", stored)
        assertEquals("fallback roundtrip", "survive-me", vault.decrypt(stored))
        assertFalse(vault.isHardwareSecure)
    }

    @Test
    fun undecryptableCiphertextYieldsEmptyCredentialInsteadOfCrash() {
        val vault = CredentialVault.forCipher(ThrowingCipher(IllegalStateException("key gone")))
        // enc:v1:-prefixed value from another device / invalidated key: the
        // credential is genuinely unusable — honest "" instead of garbage/crash.
        assertEquals("", vault.decrypt("enc:v1:AAAA"))
    }

    @Test
    fun createReturnsAWorkingVaultWithoutKeystoreProvider() {
        // On the JVM/Robolectric there is no AndroidKeyStore provider: create()
        // must still return a vault whose roundtrip works (plaintext fallback),
        // proving the "unavailable keystore never breaks the app" contract.
        val vault = CredentialVault.create()
        val stored = vault.encrypt("fallback-check")
        assertEquals("fallback-check", vault.decrypt(stored))
        assertFalse("no hardware keystore on the JVM", vault.isHardwareSecure)
    }
}
