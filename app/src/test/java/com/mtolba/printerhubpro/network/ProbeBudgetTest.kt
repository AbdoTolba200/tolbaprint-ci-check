package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §51.20 (short timeouts, bounded attempts) and §3.3 (an open port is not proof a
 * protocol works). Both rules were only comments and three drifting inline bounds before;
 * these cases pin them.
 */
class ProbeBudgetTest {

    @Test
    fun aTimeoutBelowTheFloorIsRaisedToIt() {
        assertEquals(ProbeBudget.MIN_TIMEOUT_MS, ProbeBudget.clampTimeout(0))
        assertEquals(ProbeBudget.MIN_TIMEOUT_MS, ProbeBudget.clampTimeout(50))
        assertEquals(ProbeBudget.MIN_TIMEOUT_MS, ProbeBudget.clampTimeout(-900))
    }

    @Test
    fun aTimeoutAboveTheCeilingIsLoweredToIt() {
        assertEquals(ProbeBudget.MAX_TIMEOUT_MS, ProbeBudget.clampTimeout(60_000))
        assertEquals(ProbeBudget.MAX_TIMEOUT_MS, ProbeBudget.clampTimeout(Int.MAX_VALUE))
    }

    @Test
    fun aTimeoutInsideTheWindowIsKept() {
        assertEquals(800, ProbeBudget.clampTimeout(800))
        assertEquals(ProbeBudget.MIN_TIMEOUT_MS, ProbeBudget.clampTimeout(ProbeBudget.MIN_TIMEOUT_MS))
        assertEquals(ProbeBudget.MAX_TIMEOUT_MS, ProbeBudget.clampTimeout(ProbeBudget.MAX_TIMEOUT_MS))
    }

    @Test
    fun oneAttemptPerStage() {
        // A retry loop over a LAN is what turns a scan into a battery drain, and a second
        // attempt at a silent device only doubles the wait.
        assertEquals(1, ProbeBudget.ATTEMPTS_PER_STAGE)
        assertTrue(ProbeBudget.MIN_TIMEOUT_MS < ProbeBudget.MAX_TIMEOUT_MS)
    }

    @Test
    fun aProtocolTheProbeAnsweredKeepsItsName() {
        assertEquals("IPP", ProbeBudget.capabilityLabel("IPP", proven = true))
        assertEquals("RAW", ProbeBudget.capabilityLabel("RAW", proven = true))
    }

    @Test
    fun aProtocolOnlyImpliedByAnOpenPortSaysSo() {
        // §3.3: the port is a prior. The label must not read as a working protocol.
        assertEquals("IPP (port only)", ProbeBudget.capabilityLabel("IPP", proven = false))
        assertTrue(ProbeBudget.capabilityLabel("LPD", proven = false).contains("port only"))
    }
}
