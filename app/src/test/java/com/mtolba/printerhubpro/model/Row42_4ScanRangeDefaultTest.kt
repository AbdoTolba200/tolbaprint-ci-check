package com.mtolba.printerhubpro.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 42.4: the engine refuses a sweep host outside 1..254 (HOST_OUT_OF_RANGE). The default range
 * must therefore already be inside the bound, or the first scan after a fresh install is
 * refused - which is what a model default of 255 (the broadcast address) did.
 */
class Row42_4ScanRangeDefaultTest {
    @Test
    fun row42_4_the_default_range_is_inside_the_bound_the_engine_enforces() {
        val settings = AppSettings()
        assertEquals(254, settings.scanEnd)
        assertEquals(1, settings.scanStart)
    }
}
