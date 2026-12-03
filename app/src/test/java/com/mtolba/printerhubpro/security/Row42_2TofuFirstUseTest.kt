package com.mtolba.printerhubpro.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Spec 42.2 / 42.5: first use is shown, not trusted; a changed fingerprint is refused and logged; decisions are in the log. */
class Row42_2TofuFirstUseTest {
    private val a = "ab".repeat(32)
    private val b = "cd".repeat(32)

    @Before fun reset() { TlsDecisionLog.clearForTest() }

    @Test fun firstUseIsNotPinnedUntilTheUserTrustsIt() {
        assertEquals(TlsPinStore.State.NOT_PINNED, TlsPinStore.decide("", a))
    }

    @Test fun aChangedFingerprintIsRefusedAndWrittenToTheLog() {
        val status = TlsPinStore.Status(TlsPinStore.decide(a, b), a, b)
        assertTrue(TlsPinStore.auditStatus("Printer.local", 631, status))
        val e = TlsDecisionLog.all().single()
        assertEquals(TlsDecisionLog.Decision.REFUSED_FINGERPRINT_CHANGED, e.decision)
        assertEquals("printer.local", e.host)
        assertEquals(b, e.fingerprint)
    }

    @Test fun aMatchingOrUnseenCertificateWritesNothing() {
        assertFalse(TlsPinStore.auditStatus("p", 631, TlsPinStore.Status(TlsPinStore.State.PINNED_MATCH, a, a)))
        assertFalse(TlsPinStore.auditStatus("p", 631, TlsPinStore.Status(TlsPinStore.State.NOT_PINNED, "", a)))
        assertTrue(TlsDecisionLog.all().isEmpty())
    }

    @Test fun theLogKeepsOnlyTheNewestEntriesAndFormatsStably() {
        repeat(TlsDecisionLog.MAX_ENTRIES + 5) { TlsDecisionLog.record("h$it", 631, TlsDecisionLog.Decision.TRUSTED_BY_USER, a, it.toLong()) }
        val all = TlsDecisionLog.all()
        assertEquals(TlsDecisionLog.MAX_ENTRIES, all.size)
        assertEquals("h5", all.first().host)
        assertEquals("7 tls TRUSTED_BY_USER h7:631 sha256=$a", TlsDecisionLog.line(all[2]))
    }

    @Test fun theSinkReceivesEveryDecision() {
        var seen = 0
        TlsDecisionLog.sink = { seen++ }
        TlsDecisionLog.record("p", 631, TlsDecisionLog.Decision.PIN_CLEARED, a)
        assertEquals(1, seen)
    }

    @Test fun aPolledRefusalIsWrittenOnceNotOncePerPoll() {
        val status = TlsPinStore.Status(TlsPinStore.State.PINNED_CHANGED, a, b)
        assertTrue(TlsPinStore.auditStatus("p", 631, status))
        assertFalse(TlsPinStore.auditStatus("p", 631, status))
        assertEquals(1, TlsDecisionLog.all().size)
        // A different presented certificate is a new event.
        assertTrue(TlsPinStore.auditStatus("p", 631, TlsPinStore.Status(TlsPinStore.State.PINNED_CHANGED, a, "ef".repeat(32))))
        assertEquals(2, TlsDecisionLog.all().size)
    }
}
