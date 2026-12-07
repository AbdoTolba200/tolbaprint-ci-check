package com.mtolba.printerhubpro.security

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Spec 42.2, storage part: the pin lives in the printer's profile (a per-printer record), per host and port.
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). The UI parts of 42.2 (showing the fingerprint, explicit approval, the warning
 * on change) are not covered here.
 */
class Row42_2PinStoredInPrinterProfileTests {

    private class FakeSink(var failSave: Boolean = false, var failRemove: Boolean = false) : TlsPinStore.Sink {
        val rows = linkedMapOf<Pair<String, String>, String>()
        override fun save(printerId: String, hostPort: String, fingerprint: String): Boolean {
            if (failSave) return false
            rows[printerId to hostPort] = fingerprint; return true
        }
        override fun remove(printerId: String, hostPort: String): Boolean {
            if (failRemove) return false
            rows.remove(printerId to hostPort); return true
        }
    }

    private val fp1 = "a".repeat(64)
    private val fp2 = "b".repeat(64)
    private lateinit var sink: FakeSink

    @Before fun setUp() { sink = FakeSink(); TlsPinStore.attach(sink, emptyList()) }
    @After fun tearDown() { TlsPinStore.detach() }

    @Test fun trustWritesTheRecordKeyedByPrinterIdAndHostPort() {
        // The row is what this test is about: the host is lowercased and its trailing dot stripped, and the
        // fingerprint is stored normalised. trust() also reports whether the engine took the pin, which a JVM
        // test cannot answer - that half of the contract is asserted in the test below, not here.
        TlsPinStore.trust("Printer.local.", 631, fp1.uppercase(), printerId = "p1")
        assertEquals(mapOf(("p1" to "printer.local:631") to fp1), sink.rows)
        assertEquals(fp1, TlsPinStore.pinned("printer.local", 631))
    }

    @Test fun trustReportsNotInForceWhenTheEngineDidNotTakeThePin() {
        // Fail closed (TlsPinStore.kt:268-273): the pin is stored, but the caller is not told it is in force
        // unless the engine accepted it. No engine here, so the answer is false - and the row still exists.
        // The engine is present in this lane now, so the absence is set rather than assumed; the row
        // must still be written while the caller is told the pin is not in force.
        RustNetBridge.runtimeLoadedOverrideForTest = false
        try {
            assertFalse(TlsPinStore.trust("Printer.local.", 631, fp1, printerId = "p1"))
            assertEquals(mapOf(("p1" to "printer.local:631") to fp1), sink.rows)
        } finally {
            RustNetBridge.runtimeLoadedOverrideForTest = null
        }
    }

    @Test fun pinIsComparablePerHostAndPort() {
        TlsPinStore.trust("h", 631, fp1, printerId = "p1")
        assertEquals(fp1, TlsPinStore.pinned("h", 631))
        assertEquals("", TlsPinStore.pinned("h", 443))
        assertEquals(TlsPinStore.State.PINNED_MATCH, TlsPinStore.decide(TlsPinStore.pinned("h", 631), fp1))
        assertEquals(TlsPinStore.State.PINNED_CHANGED, TlsPinStore.decide(TlsPinStore.pinned("h", 631), fp2))
    }

    @Test fun storedRowsAreLoadedAtAttachAndInvalidRowsAreNot() {
        TlsPinStore.attach(sink, listOf(
            TlsPinStore.Row("p1", "h:631", fp1),
            TlsPinStore.Row("p2", "bad:631", "not-a-fingerprint"),
            TlsPinStore.Row("", "x:631", fp2)
        ))
        assertEquals(fp1, TlsPinStore.pinned("h", 631))
        assertEquals("", TlsPinStore.pinned("bad", 631))
        assertEquals("", TlsPinStore.pinned("x", 631))
    }

    @Test fun aFailedWriteDoesNotClaimAPin() {
        sink.failSave = true
        assertFalse(TlsPinStore.trust("h", 631, fp1, printerId = "p1"))
        assertEquals("", TlsPinStore.pinned("h", 631))
        assertTrue(sink.rows.isEmpty())
    }

    @Test fun noPrinterIdMeansNoPin() {
        assertFalse(TlsPinStore.trust("h", 631, fp1))
        assertTrue(sink.rows.isEmpty())
    }

    @Test fun invalidFingerprintIsRefused() {
        assertFalse(TlsPinStore.trust("h", 631, "abc", printerId = "p1"))
        assertTrue(sink.rows.isEmpty())
    }

    @Test fun clearRemovesTheRecordAndThePin() {
        TlsPinStore.trust("h", 631, fp1, printerId = "p1")
        assertTrue(TlsPinStore.clear("h", 631))
        assertTrue(sink.rows.isEmpty())
        assertEquals("", TlsPinStore.pinned("h", 631))
    }

    @Test fun aFailedRemoveKeepsThePin() {
        TlsPinStore.trust("h", 631, fp1, printerId = "p1")
        sink.failRemove = true
        assertFalse(TlsPinStore.clear("h", 631))
        assertEquals(fp1, TlsPinStore.pinned("h", 631))
        assertEquals(1, sink.rows.size)
    }

    @Test fun forgetPrinterDropsOnlyThatPrintersPins() {
        TlsPinStore.trust("a", 631, fp1, printerId = "p1")
        TlsPinStore.trust("b", 631, fp2, printerId = "p2")
        TlsPinStore.forgetPrinter("p1")
        assertEquals("", TlsPinStore.pinned("a", 631))
        assertEquals(fp2, TlsPinStore.pinned("b", 631))
    }

    @Test fun noStoreMeansNoPinAndNothingIsClaimed() {
        TlsPinStore.detach()
        assertFalse(TlsPinStore.trust("h", 631, fp1, printerId = "p1"))
        assertFalse(TlsPinStore.clear("h", 631))
        assertEquals("", TlsPinStore.pinned("h", 631))
    }
}
