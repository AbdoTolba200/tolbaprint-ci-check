package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscoveryMessageTest {
    @Test fun eachStateMapsToExactlyOneKeyAndEveryKeyIsReachable() {
        val states = mapOf(
            "idle_no_printers" to DiscoveryMessage.key(0, 0, null),
            "idle_has_printers" to DiscoveryMessage.key(2, 0, null),
            "connected" to DiscoveryMessage.key(2, 1, null),
            "scan_done" to DiscoveryMessage.key(2, 1, false),
            "scan_failed" to DiscoveryMessage.key(0, 0, true)
        )
        states.forEach { (expected, actual) -> assertEquals(expected, actual) }
        assertEquals(DiscoveryMessage.KEYS.toSet(), states.values.toSet())
        assertEquals(DiscoveryMessage.KEYS.size, DiscoveryMessage.KEYS.toSet().size)
    }

    @Test fun scanOutcomeWinsOverSavedState() {
        assertEquals("scan_failed", DiscoveryMessage.key(5, 5, true))
        assertEquals("scan_done", DiscoveryMessage.key(0, 0, false))
    }

    @Test fun detailOnlyForFailureWithAMessage() {
        assertEquals("boom", DiscoveryMessage.detail(true, "boom"))
        assertNull(DiscoveryMessage.detail(true, null))
        assertNull(DiscoveryMessage.detail(true, "  "))
        assertNull(DiscoveryMessage.detail(false, "boom"))
        assertNull(DiscoveryMessage.detail(null, "boom"))
    }
}
