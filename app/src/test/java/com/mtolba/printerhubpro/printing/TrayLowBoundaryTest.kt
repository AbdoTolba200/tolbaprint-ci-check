package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A tray at exactly 15% reads LOW, the same as a supply at 15% ("<= 15"). */
class TrayLowBoundaryTest {

    private fun verify(level: Int) = PaperSelectionGuard.verifyManualTray(
        JobNeeds(),
        ReportedTray("t1", "Tray 1", "A4", "plain", level, true, "SNMP", 5)
    )

    @Test
    fun `14 percent is low`() {
        val r = verify(14)
        assertTrue(r.compatible)
        assertTrue(r.warnings.any { it.code == "TRAY_LOW" })
    }

    @Test
    fun `15 percent is low`() {
        val r = verify(15)
        assertTrue(r.compatible)
        assertTrue(r.warnings.any { it.code == "TRAY_LOW" })
        assertFalse(r.reasons.any { it.code == "TRAY_LEVEL" })
    }

    @Test
    fun `16 percent is not low`() {
        val r = verify(16)
        assertTrue(r.compatible)
        assertFalse(r.warnings.any { it.code == "TRAY_LOW" })
        assertTrue(r.reasons.any { it.code == "TRAY_LEVEL" })
    }
}
