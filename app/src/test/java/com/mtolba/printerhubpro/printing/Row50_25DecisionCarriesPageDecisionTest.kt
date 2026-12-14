package com.mtolba.printerhubpro.printing

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.25: a document with blank pages is detected, and the final decision shows in the print plan saved
 * with the job.
 *
 * The page's own note on the row: detection and the paper saved were witnessed, and the decision reaching the
 * saved plan was not. It could not be: PrintDecisionRecordRows wrote the printer, tray, duplex, colour,
 * margins, explanation and warnings, and had no field for a page range or for the blank pages at all - the
 * row's second half had nowhere to be true. This patch adds both to the record and this file pins them.
 *
 * What must turn these red:
 *  - writing an empty array where nobody scanned: case 2 asserts JSON null, because "we looked and found
 *    none" and "nobody looked" are different facts and a record that says the first when the second is true
 *    is the absent-as-empty mistake;
 *  - writing null where a scan did run and found nothing: case 3 asserts an empty array;
 *  - dropping either field: case 1.
 *
 * What this does not do: it does not drive the repository's write path or the database - that is
 * Row29_11DecisionRecordCapabilitiesPathTest's shape for the capability blob - and it does not re-scan the
 * document; the scan the screen already ran is the one the record carries.
 */
class Row50_25DecisionCarriesPageDecisionTest {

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
    fun `the page decision is in the saved plan`() {
        val json = JSONObject(
            PrintDecisionRecordRows.decisionJson(
                decision(),
                null,
                pageRange = "1-2,6-47",
                blankPages = listOf(5, 3, 4)
            )
        )

        assertEquals("1-2,6-47", json.getString("pageRange"))
        val blanks = json.getJSONArray("blankPages")
        assertEquals(3, blanks.length())
        // Sorted, so two records of the same decision read alike.
        assertEquals(3, blanks.getInt(0))
        assertEquals(5, blanks.getInt(2))
    }

    @Test
    fun `nobody chose a range and nobody scanned is null, not empty`() {
        val json = JSONObject(PrintDecisionRecordRows.decisionJson(decision(), null))

        assertTrue(json.has("pageRange"))
        assertTrue(json.isNull("pageRange"))
        assertTrue(json.has("blankPages"))
        assertTrue("a scan nobody ran is not a scan that found nothing", json.isNull("blankPages"))
    }

    @Test
    fun `a scan that found nothing is an empty list, not null`() {
        val json = JSONObject(
            PrintDecisionRecordRows.decisionJson(decision(), null, pageRange = "All", blankPages = emptyList())
        )

        assertEquals("All", json.getString("pageRange"))
        assertFalse("the scan ran: this is an answer, not a missing one", json.isNull("blankPages"))
        assertEquals(0, json.getJSONArray("blankPages").length())
    }
}
