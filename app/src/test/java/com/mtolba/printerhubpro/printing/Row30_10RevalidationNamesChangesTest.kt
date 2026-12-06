package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 30.10: comparing a fresh decision with the previous one names each change, and demands the user
 * be asked again when the previous decision had no printer.
 *
 * PrintDecisionRevalidationTest has both cases, but the tray case only checks that a TRAY_CHANGED
 * code exists. Row 30.10 says the change is named, so these read the message for both trays.
 */
class Row30_10RevalidationNamesChangesTest {

    private fun decision(printerId: String?, trayId: String?, trayName: String?) =
        PrintDecisionRevalidation.fromUi(
            printerId = printerId,
            printerName = printerId,
            trayId = trayId,
            trayName = trayName,
            duplex = false,
            color = false
        )

    /**
     * Fails at PrintDecisionRevalidation.kt:130-136 (the TRAY_CHANGED reason) if the text stops naming
     * the previous tray or the new one, or if the change is not reported at all. mustReaskUser must
     * also be true: a named change that does not re-ask would be sent silently.
     */
    @Test
    fun `a changed tray is named with both trays`() {
        val result = PrintDecisionRevalidation.compare(
            decision("p1", "t1", "Tray 1"),
            decision("p1", "t2", "Tray 2")
        )
        val change = result.changes.single()
        assertEquals("TRAY_CHANGED", change.code)
        assertTrue(change.textAr, change.textAr.contains("Tray 1"))
        assertTrue(change.textAr, change.textAr.contains("Tray 2"))
        assertTrue(result.mustReaskUser)
        assertFalse(result.valid)
    }

    /**
     * Fails at PrintDecisionRevalidation.kt:111-117 if a previous decision with no printer returns
     * valid or stops asking the user. The comparison must not run on it at all: even a fresh decision
     * with a clean tray gives exactly the one NO_PREVIOUS_DECISION change.
     */
    @Test
    fun `a previous decision with no printer asks the user again`() {
        val result = PrintDecisionRevalidation.compare(
            decision(null, "t1", "Tray 1"),
            decision("p1", "t1", "Tray 1")
        )
        assertTrue(result.mustReaskUser)
        assertFalse(result.valid)
        assertEquals(listOf("NO_PREVIOUS_DECISION"), result.changes.map { it.code })
    }

    /**
     * Control: identical decisions are valid and do not re-ask, so the two tests above fail for the
     * change and not because compare() always re-asks.
     */
    @Test
    fun `an unchanged decision is valid and does not re-ask`() {
        val result = PrintDecisionRevalidation.compare(
            decision("p1", "t1", "Tray 1"),
            decision("p1", "t1", "Tray 1")
        )
        assertTrue(result.valid)
        assertFalse(result.mustReaskUser)
        assertTrue(result.changes.isEmpty())
    }
}
