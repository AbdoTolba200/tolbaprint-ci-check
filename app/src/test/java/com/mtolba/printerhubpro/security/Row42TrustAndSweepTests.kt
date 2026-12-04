package com.mtolba.printerhubpro.security

import com.mtolba.printerhubpro.network.NetworkTrustGate
import com.mtolba.printerhubpro.network.SweepPlan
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

class Row42_3NoAutoConnectOnPublicOrUntrustedNetworkTest {
    @Test
    fun aPublicAddressIsBlockedAndAnUnconfirmedPrivateNetworkAsksTheUser() {
        assertEquals(NetworkTrustGate.Decision.BLOCK_PUBLIC, NetworkTrustGate.decide("8.8.8.8", "id", setOf("id")))
        assertEquals(NetworkTrustGate.Decision.BLOCK_PUBLIC, NetworkTrustGate.decide("", "id", setOf("id")))
        assertEquals(NetworkTrustGate.Decision.ASK_USER, NetworkTrustGate.decide("192.168.1.5", "id", emptySet()))
        assertEquals(NetworkTrustGate.Decision.ASK_USER, NetworkTrustGate.decide("192.168.1.5", "", setOf("id")))
    }

    @Test
    fun onlyAConfirmedPrivateNetworkMayConnectAutomatically() {
        assertEquals(NetworkTrustGate.Decision.ALLOW, NetworkTrustGate.decide("192.168.1.5", "id", setOf("id")))
        assertTrue(NetworkTrustGate.mayConnectAutomatically("192.168.1.5", "id", setOf("id")))
        assertFalse(NetworkTrustGate.mayConnectAutomatically("192.168.1.5", "other", setOf("id")))
    }

    @Test
    fun anUnreadableGatewayFailsClosedToAsk() {
        val e = NetworkTrustGate.evaluate(true, "192.168.1.5", 0, "", emptySet())
        assertEquals(NetworkTrustGate.Decision.ASK_USER, e.decision)
        assertFalse(e.readable)
        assertEquals(NetworkTrustGate.Decision.BLOCK_PUBLIC, NetworkTrustGate.evaluate(true, "8.8.8.8", 24, "8.8.8.1", emptySet()).decision)
    }

    @Test
    fun theNetworkIdIsStableAndDiffersAcrossNetworks() {
        val a = NetworkTrustGate.networkId("192.168.1.5", 24, "192.168.1.1")
        assertEquals(a, NetworkTrustGate.networkId("192.168.1.77", 24, "192.168.1.1"))
        assertNotEquals(a, NetworkTrustGate.networkId("192.168.2.5", 24, "192.168.2.1"))
        assertEquals("", NetworkTrustGate.networkId("not-an-ip", 24, "192.168.1.1"))
    }
}

class Row42_4SubnetSweepBoundsTest {
    @Test
    fun aPrivateSlash24IsPlannedWithinTheHostRange() {
        val p = SweepPlan.plan("192.168.1.", 0, 300)
        assertEquals("", p.refusal)
        assertEquals(1, p.hosts.first())
        assertEquals(254, p.hosts.last())
    }

    @Test
    fun aNonPrivateOrMalformedPrefixIsRefusedWithNoHosts() {
        assertTrue(SweepPlan.plan("8.8.8", 1, 254).hosts.isEmpty())
        assertTrue(SweepPlan.plan("8.8.8", 1, 254).refusal.isNotEmpty())
        assertTrue(SweepPlan.plan("192.168", 1, 254).hosts.isEmpty())
        assertTrue(SweepPlan.plan("192.168.1.", 200, 100).hosts.isEmpty())
    }

    @Test
    fun theRequestRateIsLimitedAndTheUserIsToldBeforeTheSweep() {
        assertEquals(32, SweepPlan.MAX_CONCURRENCY)
        assertEquals(0L, SweepPlan.startOffsetMs(0))
        assertEquals(10L * 253, SweepPlan.startOffsetMs(253))
        assertTrue(SweepPlan.SCAN_NOTICE.contains("local network"))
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
