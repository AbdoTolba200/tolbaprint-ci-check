package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 42.4: a stored range predates the engine's bound. Reading it repairs it, so a stored 255
 * (the old model default) or a stored 0 is not sent to an engine that will refuse it.
 * Kotlin is not choosing the bound here; it is fixing data written before the bound existed.
 */
class Row42_4StoredScanRangeRepairTest {
    @Test
    fun row42_4_a_stored_broadcast_address_is_repaired_to_the_last_usable_host() {
        assertEquals(254, repairedScanEnd(255))
        assertEquals(254, repairedScanEnd(null))
        assertEquals(254, repairedScanEnd(254))
    }

    @Test
    fun row42_4_a_stored_start_below_the_network_address_is_repaired() {
        assertEquals(1, repairedScanStart(0))
        assertEquals(1, repairedScanStart(null))
        assertEquals(7, repairedScanStart(7))
    }
}
