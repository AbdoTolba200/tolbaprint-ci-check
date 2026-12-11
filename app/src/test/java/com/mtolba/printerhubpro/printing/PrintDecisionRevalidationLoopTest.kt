package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 7b P1: a warning the user already saw must not re-ask on every revalidation. */
class PrintDecisionRevalidationLoopTest {

    private fun decision(
        printerId: String? = "p1",
        trayId: String? = "t1",
        duplex: Boolean = false,
        color: Boolean = false,
        warnings: List<Reason> = emptyList(),
        needsConfirmation: Boolean = false
    ) = PrintDecision(
        chosenPrinterId = printerId,
        chosenPrinterName = "Printer 1",
        eligible = emptyList(),
        rejected = emptyList(),
        tray = TrayDecision(trayId, "Tray 1", emptyList(), null),
        duplex = duplex,
        color = color,
        warnings = warnings,
        explanation = emptyList(),
        snapshotFacts = emptyList(),
        needsUserConfirmation = needsConfirmation,
        autoPickAllowed = true,
        confidence = FactConfidence.REPORTED
    )

    @Test
    fun `a persistent material warning re-asks once, not forever`() {
        val fresh = decision(warnings = listOf(Reason("TRAY_LOW", "ورق منخفض", "snmp")))
        // The UI showed that warning when the user confirmed.
        val previous = PrintDecisionRevalidation.fromUi(
            printerId = "p1", printerName = "Printer 1", trayId = "t1", trayName = "Tray 1",
            duplex = false, color = false, shownWarnings = listOf(PrintDecisionRevalidation.ShownWarning("p1", "TRAY_LOW"))
        )
        val result = PrintDecisionRevalidation.compare(previous, fresh)
        assertTrue(result.valid)
        assertFalse(result.mustReaskUser)
        assertTrue(result.changes.isEmpty())
    }

    @Test
    fun `a new material warning still re-asks`() {
        val fresh = decision(warnings = listOf(
            Reason("TRAY_LOW", "ورق منخفض", "snmp"),
            Reason("SUPPLY_LOW", "حبر منخفض", "snmp", params = mapOf("channel" to "black"))
        ))
        val previous = PrintDecisionRevalidation.fromUi(
            printerId = "p1", printerName = "Printer 1", trayId = "t1", trayName = "Tray 1",
            duplex = false, color = false, shownWarnings = listOf(PrintDecisionRevalidation.ShownWarning("p1", "TRAY_LOW"))
        )
        val result = PrintDecisionRevalidation.compare(previous, fresh)
        assertTrue(result.mustReaskUser)
        assertEquals(listOf("SUPPLY_LOW"), result.changes.map { it.code })
        assertEquals("black", result.changes.single().params?.get("channel"))
    }

    @Test
    fun `without shown codes the old loop still reproduces, which is why they are required`() {
        val fresh = decision(warnings = listOf(Reason("TRAY_LOW", "ورق منخفض", "snmp")))
        val previous = PrintDecisionRevalidation.fromUi(
            printerId = "p1", printerName = "Printer 1", trayId = "t1", trayName = "Tray 1",
            duplex = false, color = false
        )
        assertTrue(PrintDecisionRevalidation.compare(previous, fresh).mustReaskUser)
    }

    @Test
    fun `an immaterial warning never re-asks`() {
        val fresh = decision(warnings = listOf(Reason("COLOUR_CONTENT", "ألوان", null)))
        val previous = PrintDecisionRevalidation.fromUi(
            printerId = "p1", printerName = "Printer 1", trayId = "t1", trayName = "Tray 1",
            duplex = false, color = false
        )
        assertTrue(PrintDecisionRevalidation.compare(previous, fresh).valid)
    }

    @Test
    fun `a previous decision that already needed confirmation does not re-ask on that ground alone`() {
        val fresh = decision(needsConfirmation = true)
        val previous = PrintDecisionRevalidation.fromUi(
            printerId = "p1", printerName = "Printer 1", trayId = "t1", trayName = "Tray 1",
            duplex = false, color = false, previouslyNeedsConfirmation = true
        )
        val result = PrintDecisionRevalidation.compare(previous, fresh)
        assertFalse(result.mustReaskUser)
        assertTrue(result.valid)
    }
}
