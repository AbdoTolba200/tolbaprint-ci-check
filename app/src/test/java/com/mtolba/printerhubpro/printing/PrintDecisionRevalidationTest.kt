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
        val blocker = Reason(
            "STATE_BLOCKS_PRINTING", "حالة تمنع الطباعة الآن: media-jam.", "IPP",
            params = mapOf("state" to "media-jam")
        )
        val fresh = decision(
            printerId = null,
            rejected = listOf(PrinterEvaluation("p1", "p1", false, 0.0, listOf(blocker), emptyList()))
        )
        val result = PrintDecisionRevalidation.compare(decision(), fresh)
        assertFalse(result.valid)
        assertTrue(result.mustReaskUser)
        // The change carries the blocker's own code rather than PRINTER_CHANGED: a dialog that says
        // "the printer changed" over a media jam is the wrong sentence. Both original assertions hold.
        assertEquals("STATE_BLOCKS_PRINTING", result.changes.first().code)
        assertEquals("media-jam", result.changes.first().params?.get("state"))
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
            decision(warnings = listOf(Reason("SUPPLY_LOW", "K: 4% فقط.", "SNMP", params = mapOf("channel" to "K"))))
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
    @Test
    fun `a finishing the printer stopped reporting is named, not folded into a changed printer`() {
        // 34.11 / 30.2: the fresh decision rules the printer out because it reported finishings and did
        // not list the staple. The change has to carry the engine's own code, both of its sentences and
        // its source, so the person is told which setting stopped the job. Before this, the blocker was
        // pasted into a PRINTER_CHANGED sentence, which made a finishing refusal read as "the printer's
        // state changed".
        val blocker = Reason(
            "FINISHING_UNSUPPORTED",
            "التشطيب staple مطلوب والطابعة لا تعلنه.",
            "IPP",
            params = mapOf("finishing" to "staple"),
            textEn = "Staple is required and the printer does not declare it."
        )
        val fresh = decision(
            printerId = null,
            rejected = listOf(PrinterEvaluation("p1", "p1", false, 0.0, listOf(blocker), emptyList()))
        )
        val result = PrintDecisionRevalidation.compare(decision(), fresh)
        assertTrue(result.mustReaskUser)
        val change = result.changes.first()
        assertEquals("FINISHING_UNSUPPORTED", change.code)
        assertEquals("التشطيب staple مطلوب والطابعة لا تعلنه.", change.textAr)
        assertEquals("Staple is required and the printer does not declare it.", change.textEn)
        assertEquals("IPP", change.source)
        assertEquals("staple", change.params?.get("finishing"))
    }

    @Test
    fun `a rejection with no blocker still reads as a changed printer`() {
        // The no-blocker branch keeps the old code and the old sentence: with nothing named, "the
        // printer changed" is the only true thing to say.
        val result = PrintDecisionRevalidation.compare(decision(), decision(printerId = null))
        assertTrue(result.mustReaskUser)
        assertEquals("PRINTER_CHANGED", result.changes.single().code)
        assertTrue(result.changes.single().textAr.contains("لم تعد مؤهلة"))
    }
}
