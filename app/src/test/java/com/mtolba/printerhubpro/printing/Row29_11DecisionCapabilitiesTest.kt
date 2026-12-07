package com.mtolba.printerhubpro.printing

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 29.11: the decision record carries the capability set the decision rested on.
 *
 * decisionJson wrote the chosen printer, tray, duplex, colour, margins, explanation, warnings,
 * snapshotFacts, weights and blockers - but not the capabilities, and snapshotFacts are human strings about
 * the printer, not capabilities. The set is stored as the blob the planner read, and a record that has none
 * stores JSON null: unknown, not "this printer reports no capabilities".
 *
 * Mutation that turns these red: delete the capabilitiesAtDecision put, or write an empty object where the
 * blob is absent.
 */
class Row29_11DecisionCapabilitiesTest {

    private fun decision(): PrintDecision = PrintDecision(
        chosenPrinterId = "p1",
        chosenPrinterName = "Office LaserJet",
        eligible = emptyList(),
        rejected = emptyList(),
        tray = TrayDecision(trayId = null, trayName = null, reasons = emptyList(), warning = null),
        duplex = false,
        color = false,
        warnings = emptyList(),
        explanation = emptyList(),
        snapshotFacts = emptyList(),
        needsUserConfirmation = false,
        autoPickAllowed = true,
        confidence = FactConfidence.REPORTED
    )

    @Test
    fun `the stored capability blob is in the record`() {
        val blob = """{"ippBorderlessSupported":true,"ippMinMarginMm":0}"""
        val json = JSONObject(PrintDecisionRecordRows.decisionJson(decision(), blob))
        assertTrue(json.has("capabilitiesAtDecision"))
        val stored = json.getJSONObject("capabilitiesAtDecision")
        assertEquals(true, stored.getBoolean("ippBorderlessSupported"))
        assertEquals(0, stored.getInt("ippMinMarginMm"))
    }

    @Test
    fun `a record with no capability blob says it does not know`() {
        for (blob in listOf(null, "", "   ")) {
            val json = JSONObject(PrintDecisionRecordRows.decisionJson(decision(), blob))
            assertTrue(json.has("capabilitiesAtDecision"))
            assertTrue(json.isNull("capabilitiesAtDecision"))
            assertFalse(json.opt("capabilitiesAtDecision") is JSONObject)
        }
    }

    @Test
    fun `an unreadable blob is unknown rather than empty`() {
        val json = JSONObject(PrintDecisionRecordRows.decisionJson(decision(), "{not json"))
        assertTrue(json.isNull("capabilitiesAtDecision"))
    }
}
