package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Row42_4SweepBoundsTest {
    @Test fun aPrivateSlash24IsCappedToHosts1To254() {
        val plan = SweepPlan.plan("192.168.1", 0, 255)
        assertEquals("", plan.refusal)
        assertEquals(254, plan.hosts.size)
        assertEquals(1, plan.hosts.first())
        assertEquals(254, plan.hosts.last())
    }

    @Test fun aPublicPrefixIsRefusedAndYieldsNoHosts() {
        val plan = SweepPlan.plan("8.8.8", 1, 254)
        assertTrue(plan.refusal.isNotEmpty())
        assertTrue(plan.hosts.isEmpty())
    }

    @Test fun loopbackAndMalformedPrefixesAreRefused() {
        listOf("127.0.0", "192.168", "192.168.1.1", "abc.def.ghi", "300.1.1", "").forEach {
            assertTrue(it, SweepPlan.plan(it, 1, 254).hosts.isEmpty())
        }
    }

    @Test fun anEmptyRangeIsRefused() {
        assertTrue(SweepPlan.plan("10.0.0", 200, 100).hosts.isEmpty())
    }

    @Test fun concurrencyIsBounded() {
        assertTrue(SweepPlan.MAX_CONCURRENCY in 1..64)
    }

    @Test fun probeStartsAreRateLimitedAndTheUserGetsANotice() {
        assertEquals(0L, SweepPlan.startOffsetMs(0))
        assertEquals(10L * SweepPlan.MIN_PROBE_INTERVAL_MS / 10L * 10L, SweepPlan.startOffsetMs(10))
        assertTrue(SweepPlan.startOffsetMs(253) > SweepPlan.startOffsetMs(1))
        assertEquals(0L, SweepPlan.startOffsetMs(-5))
        assertTrue(SweepPlan.SCAN_NOTICE.contains("local network"))
    }
}
