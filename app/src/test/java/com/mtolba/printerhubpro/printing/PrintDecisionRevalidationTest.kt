package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintDecisionRevalidationTest {

    private fun decision(
        printerId: String? = "p1",
        trayId: String? = "tray-1",
        trayName: String? = "Tray 1",
        duplex: Boolean = true,
        color: Boolean = true,
        warnings: List<Reason> = emptyList(),
        needsUserConfirmation: Boolean = false,
        rejected: List<PrinterEvaluation> = emptyList()
    ) = PrintDecision(
        chosenPrinterId = printerId,
        chosenPrinterName = printerId,
        eligible = emptyList(),
        rejected = rejected,
        tray = TrayDecision(trayId, trayName, emptyList(), null),
        duplex = duplex,
        color = color,
        warnings = warnings,
        explanation = emptyList(),
        snapshotFacts = emptyList(),
        needsUserConfirmation = needsUserConfirmation,
        autoPickAllowed = true,
        confidence = FactConfidence.CONFIRMED
    )

    @Test
    fun `unchanged state stays valid`() {
        val result = PrintDecisionRevalidation.compare(decision(), decision())
        assertTrue(result.valid)
        assertFalse(result.mustReaskUser)
        assertTrue(result.changes.isEmpty())
    }

    @Test
    fun `printer that became invalid asks the user with the blocker`() {
        val blocker = Reason("STATE_MEDIA-JAM", "حالة تمنع الطباعة الآن: media-jam.", "IPP")
        val fresh = decision(
            printerId = null,
            rejected = listOf(PrinterEvaluation("p1", "p1", false, 0.0, listOf(blocker), emptyList()))
        )
        val result = PrintDecisionRevalidation.compare(decision(), fresh)
        assertFalse(result.valid)
        assertTrue(result.mustReaskUser)
        assertEquals("PRINTER_CHANGED", result.changes.first().code)
        assertTrue(result.changes.first().textAr.contains("media-jam"))
    }

    @Test
    fun `tray change is reported`() {
        val result = PrintDecisionRevalidation.compare(decision(), decision(trayId = "tray-2", trayName = "Tray 2"))
        assertFalse(result.valid)
        assertTrue(result.changes.any { it.code == "TRAY_CHANGED" })
    }

    @Test
    fun `colour and duplex changes are reported separately`() {
        val result = PrintDecisionRevalidation.compare(decision(), decision(duplex = false, color = false))
        assertTrue(result.changes.any { it.code == "DUPLEX_CHANGED" })
        assertTrue(result.changes.any { it.code == "COLOR_CHANGED" })
    }

    @Test
    fun `a new material warning re-asks but a cosmetic one does not`() {
        val material = PrintDecisionRevalidation.compare(
            decision(),
            decision(warnings = listOf(Reason("SUPPLY_LOW_K", "K: 4% فقط.", "SNMP")))
        )
        assertTrue(material.mustReaskUser)

        val cosmetic = PrintDecisionRevalidation.compare(
            decision(),
            decision(warnings = listOf(Reason("PAGES_UNKNOWN", "عدد الصفحات غير معروف.", null)))
        )
        assertFalse(cosmetic.mustReaskUser)
    }

    @Test
    fun `warnings the user already saw are not reported again`() {
        val warning = Reason("STALE_STATE", "بيانات قديمة.", "IPP")
        val result = PrintDecisionRevalidation.compare(decision(warnings = listOf(warning)), decision(warnings = listOf(warning)))
        assertTrue(result.changes.isEmpty())
    }

    @Test
    fun `fresh decision that now needs confirmation re-asks`() {
        val result = PrintDecisionRevalidation.compare(decision(), decision(needsUserConfirmation = true))
        assertTrue(result.mustReaskUser)
    }

    @Test
    fun `fromUi rebuilds the shown fields only`() {
        val previous = PrintDecisionRevalidation.fromUi("p1", "P1", "tray-1", "Tray 1", duplex = true, color = false)
        assertEquals("p1", previous.chosenPrinterId)
        assertEquals("tray-1", previous.tray.trayId)
        assertTrue(previous.duplex)
        assertFalse(previous.color)
        assertTrue(previous.warnings.isEmpty())
    }

    @Test
    fun `no previous printer is not silently valid`() {
        val result = PrintDecisionRevalidation.compare(decision(printerId = null), decision())
        assertFalse(result.valid)
        assertTrue(result.mustReaskUser)
        assertEquals("NO_PREVIOUS_DECISION", result.changes.single().code)
    }
}
