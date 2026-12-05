package com.mtolba.printerhubpro.security

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val FP_A = "aabbccddeeff00112233445566778899aabbccddeeff00112233445566778899"
private const val FP_B = "0011223344556677889900112233445566778899001122334455667788990011"

class Row42_1SelfSignedPrinterCanStillUseIppsTest {
    @Test
    fun aSelfSignedPrinterWithAUserPinIsAMatchNotAFailure() {
        assertEquals(TlsPinStore.State.PINNED_MATCH, TlsPinStore.decide(FP_A, FP_A))
    }

    @Test
    fun withoutAPinTheStateIsNotPinnedSoTheUserIsAskedAndNothingIsSilentlyAccepted() {
        assertEquals(TlsPinStore.State.NOT_PINNED, TlsPinStore.decide("", FP_A))
        assertEquals(TlsPinStore.State.NO_CERT_SEEN, TlsPinStore.decide("", ""))
    }
}

class Row42_2TrustOnFirstUsePolicyTest {
    @Test
    fun onlyAFullSha256FingerprintIsAcceptedInAnyCommonFormatAndNormalised() {
        assertTrue(TlsPinStore.isValid(FP_A))
        val colon = FP_A.chunked(2).joinToString(":").uppercase()
        assertTrue(TlsPinStore.isValid(colon))
        assertEquals(FP_A, TlsPinStore.normalize(colon))
        assertFalse(TlsPinStore.isValid(FP_A.dropLast(2)))
        assertFalse(TlsPinStore.isValid(FP_A.replaceRange(0, 2, "zz")))
    }

    @Test
    fun aChangedFingerprintIsReportedAsChangedNeverAsAMatchOrSilentlyRepinned() {
        assertEquals(TlsPinStore.State.PINNED_CHANGED, TlsPinStore.decide(FP_A, FP_B))
        assertEquals(TlsPinStore.State.PINNED_NOT_SEEN, TlsPinStore.decide(FP_A, ""))
    }

    @Test
    fun pinsAreKeyedPerHostAndPortCaseInsensitively() {
        assertEquals("printer.local:443", TlsPinStore.key(" Printer.Local. ", 443))
        assertNotEquals(TlsPinStore.key("p", 443), TlsPinStore.key("p", 8443))
    }
}

class Row42_5SelfSignedDecisionIsLoggedTest {
    @Before fun reset() = TlsDecisionLog.clearForTest()
    @After fun cleanup() = TlsDecisionLog.clearForTest()

    @Test
    fun aChangedFingerprintIsLoggedOnceNotOncePerPoll() {
        val status = TlsPinStore.Status(TlsPinStore.State.PINNED_CHANGED, FP_A, FP_B)
        assertTrue(TlsPinStore.auditStatus("p.local", 443, status))
        assertFalse(TlsPinStore.auditStatus("p.local", 443, status))
        val e = TlsDecisionLog.all().single()
        assertEquals(TlsDecisionLog.Decision.REFUSED_FINGERPRINT_CHANGED, e.decision)
        assertEquals(FP_B, e.fingerprint)
    }

    @Test
    fun aMatchOrUnpinnedStateWritesNothing() {
        assertFalse(TlsPinStore.auditStatus("p.local", 443, TlsPinStore.Status(TlsPinStore.State.PINNED_MATCH, FP_A, FP_A)))
        assertFalse(TlsPinStore.auditStatus("p.local", 443, TlsPinStore.Status(TlsPinStore.State.NOT_PINNED, "", FP_A)))
        assertTrue(TlsDecisionLog.all().isEmpty())
    }

    @Test
    fun logLinesCarryTheDecisionHostAndFingerprintAndNoCredential() {
        val e = TlsDecisionLog.record("P.Local.", 443, TlsDecisionLog.Decision.TRUSTED_BY_USER, FP_A.uppercase(), atMs = 5L)
        assertEquals("5 tls TRUSTED_BY_USER p.local:443 sha256=$FP_A", TlsDecisionLog.line(e))
    }

    @Test
    fun theLogKeepsOnlyTheNewestEntries() {
        repeat(TlsDecisionLog.MAX_ENTRIES + 5) { TlsDecisionLog.record("h", it, TlsDecisionLog.Decision.PIN_CLEARED, "") }
        assertEquals(TlsDecisionLog.MAX_ENTRIES, TlsDecisionLog.all().size)
        assertEquals(5, TlsDecisionLog.all().first().port)
    }
}
