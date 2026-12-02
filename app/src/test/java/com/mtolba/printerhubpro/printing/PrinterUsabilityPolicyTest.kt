package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Hand-written expectations from the rules: order OFFLINE, NEEDS_TRUST; nothing else is emitted. */
class PrinterUsabilityPolicyTest {
    private val now = 1_000_000L
    private val probe = 990_000L
    private val window = 20_000L

    private fun ev(
        probeAt: Long? = probe,
        online: PrinterOnlineState? = PrinterOnlineState.ONLINE,
        reach: ReachabilityTruth? = ReachabilityTruth.REACHABLE,
        protocols: Boolean = true,
        trust: Boolean? = false
    ) = UsabilityEvidence(probeAt, online, reach, protocols, trust, now, window)

    @Test
    fun offlineCarriesTheProbeTimeAndTheEngineWindow() {
        val u = PrinterUsabilityPolicy.compose(ev(online = PrinterOnlineState.OFFLINE))!!
        assertEquals(UsabilityState.OFFLINE, u.state)
        assertEquals(probe, u.observedAtMs)
        assertEquals(window, u.validForMs)
    }

    @Test
    fun unreachableCountsAsOffline() {
        val u = PrinterUsabilityPolicy.compose(ev(online = null, reach = ReachabilityTruth.UNREACHABLE))!!
        assertEquals(UsabilityState.OFFLINE, u.state)
    }

    @Test
    fun offlineBeatsNeedsTrust() {
        val u = PrinterUsabilityPolicy.compose(ev(online = PrinterOnlineState.OFFLINE, trust = true, protocols = false))!!
        assertEquals(UsabilityState.OFFLINE, u.state)
    }

    @Test
    fun noProtocolIsNeverEmittedNotEvenWithAProbe() {
        assertNull(PrinterUsabilityPolicy.compose(ev(protocols = false)))
        assertNull(PrinterUsabilityPolicy.compose(ev(protocols = false, trust = true)))
    }

    @Test
    fun needsTrustIsReadNowNotFromTheProbe() {
        val u = PrinterUsabilityPolicy.compose(ev(trust = true))!!
        assertEquals(UsabilityState.NEEDS_TRUST, u.state)
        assertEquals(now, u.observedAtMs)
    }

    @Test
    fun aHealthyPrinterEmitsNothing() {
        assertNull(PrinterUsabilityPolicy.compose(ev()))
        assertNull(PrinterUsabilityPolicy.compose(ev(trust = null)))
        assertNull(PrinterUsabilityPolicy.compose(ev(online = PrinterOnlineState.BUSY)))
        assertNull(PrinterUsabilityPolicy.compose(ev(online = PrinterOnlineState.UNKNOWN)))
        assertNull(PrinterUsabilityPolicy.compose(ev(probeAt = null)))
    }

    @Test
    fun aProbeTimeInTheFutureOrZeroIsNotUsed() {
        assertNull(PrinterUsabilityPolicy.compose(ev(probeAt = now + 1, online = PrinterOnlineState.OFFLINE)))
        assertNull(PrinterUsabilityPolicy.compose(ev(probeAt = 0L, online = PrinterOnlineState.OFFLINE)))
    }

    @Test
    fun onlyOfflineAndNeedsTrustAreEverProduced() {
        val all = listOf(
            ev(), ev(online = PrinterOnlineState.BUSY), ev(online = PrinterOnlineState.DEGRADED),
            ev(online = PrinterOnlineState.OFFLINE), ev(protocols = false), ev(trust = true), ev(trust = null)
        ).mapNotNull { PrinterUsabilityPolicy.compose(it)?.state }
        assertEquals(setOf(UsabilityState.OFFLINE, UsabilityState.NEEDS_TRUST), all.toSet())
    }

    @Test
    fun bridgeMapHasTheThreeKeys() {
        val m = PrinterUsability(UsabilityState.OFFLINE, probe, window).toBridgeMap()
        assertEquals(mapOf<String, Any>("state" to "OFFLINE", "observedAtMs" to probe, "validForMs" to window), m)
    }
}
