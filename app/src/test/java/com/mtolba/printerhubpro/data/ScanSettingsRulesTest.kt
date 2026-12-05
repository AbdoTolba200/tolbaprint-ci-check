package com.mtolba.printerhubpro.data

import com.mtolba.printerhubpro.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSettingsRulesTest {
    private val base = AppSettings()

    @Test
    fun subnetNeedsThreeOctetsInRange() {
        assertTrue(ScanSettingsRules.validSubnet("192.168.1"))
        assertFalse(ScanSettingsRules.validSubnet("192.168.1.0"))
        assertFalse(ScanSettingsRules.validSubnet("192.168"))
        assertFalse(ScanSettingsRules.validSubnet("192.168.256"))
        assertFalse(ScanSettingsRules.validSubnet("a.b.c"))
        assertFalse(ScanSettingsRules.validSubnet(""))
    }

    @Test
    fun validEditsAreApplied() {
        val out = ScanSettingsRules.apply(base, "10.0.5", 10, 200, 800)
        assertEquals("10.0.5", out.defaultSubnet)
        assertEquals(10, out.scanStart)
        assertEquals(200, out.scanEnd)
        assertEquals(800, out.timeoutMs)
    }

    @Test
    fun invalidEditsLeaveTheStoredValueAlone() {
        val out = ScanSettingsRules.apply(base, "10.0", 0, 300, 5)
        assertEquals(base, out)
    }

    @Test
    fun startAboveStoredEndIsRefusedAndRangeIsAtomic() {
        val narrowed = base.copy(scanEnd = 50)
        assertEquals(narrowed, ScanSettingsRules.apply(narrowed, null, 100, null, null))
        assertEquals(narrowed.copy(scanStart = 20), ScanSettingsRules.apply(narrowed, null, 20, null, null))
    }

    @Test
    fun nothingSentChangesNothing() {
        assertEquals(base, ScanSettingsRules.apply(base, null, null, null, null))
    }

    @Test
    fun timeoutBounds() {
        assertTrue(ScanSettingsRules.validTimeout(100))
        assertTrue(ScanSettingsRules.validTimeout(10_000))
        assertFalse(ScanSettingsRules.validTimeout(99))
        assertFalse(ScanSettingsRules.validTimeout(10_001))
    }
}