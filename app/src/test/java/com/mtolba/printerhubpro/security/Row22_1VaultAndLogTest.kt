package com.mtolba.printerhubpro.security

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Row22_1VaultAndLogTest {
    private class FailingCipher : CredentialCipher {
        override fun encrypt(plain: String): String = throw IllegalStateException("key invalidated")
        override fun decrypt(stored: String): String = throw IllegalStateException("x")
        override fun isHardwareSecure() = false
    }

    @Test fun Row22_1_Bullet4_PlaintextFallbackIsCountedSoItCannotBeSilent() {
        val bad = CredentialVault.forCipher(FailingCipher())
        assertEquals(0, bad.plaintextFallbackCount)
        assertEquals("secret", bad.encrypt("secret"))
        assertEquals(1, bad.plaintextFallbackCount)
    }

    @Test fun Row22_1_Bullet4_WorkingCipherNeverFallsBackAndStoredValueHidesThePassword() {
        val v = CredentialVault.forCipher(SoftwareAesGcmCipher())
        val stored = v.encrypt("hunter2-printer-pass")
        assertTrue(v.isEncrypted(stored))
        assertFalse(stored.contains("hunter2"))
        assertEquals("hunter2-printer-pass", v.decrypt(stored))
        assertEquals(0, v.plaintextFallbackCount)
    }

    @Test fun Row22_1_Bullet9_TlsDecisionsSurviveARestartAndExport() {
        val f = File.createTempFile("tls", ".jsonl"); f.delete()
        TlsDecisionLog.clearForTest()
        TlsDecisionFileSink(f).attach()
        TlsDecisionLog.record("Printer.Local.", 443, TlsDecisionLog.Decision.TRUSTED_BY_USER, "AB:CD", atMs = 5)
        TlsDecisionLog.record("printer.local", 443, TlsDecisionLog.Decision.REFUSED_FINGERPRINT_CHANGED, "EF01", atMs = 6)
        // simulate a restart: memory cleared, a new sink reads the file
        TlsDecisionLog.clearForTest()
        val sink2 = TlsDecisionFileSink(f)
        sink2.attach()
        val all = TlsDecisionLog.all()
        assertEquals(2, all.size)
        assertEquals(TlsDecisionLog.Decision.REFUSED_FINGERPRINT_CHANGED, all[1].decision)
        assertEquals("printer.local", all[0].host)
        assertEquals("5 tls TRUSTED_BY_USER printer.local:443 sha256=abcd\n6 tls REFUSED_FINGERPRINT_CHANGED printer.local:443 sha256=ef01", sink2.exportText())
        TlsDecisionLog.clearForTest()
    }

    @Test fun Row22_1_Bullet9_UnreadableLinesAreSkippedAndNothingSecretIsStored() {
        val f = File.createTempFile("tls", ".jsonl")
        f.writeText("garbage\n{\"at\":1,\"host\":\"h\",\"port\":631,\"decision\":\"PIN_CLEARED\",\"fp\":\"aa\"}\n")
        val got = TlsDecisionFileSink(f).load()
        assertEquals(1, got.size)
        assertFalse(f.readText().contains("password", ignoreCase = true))
    }
}
