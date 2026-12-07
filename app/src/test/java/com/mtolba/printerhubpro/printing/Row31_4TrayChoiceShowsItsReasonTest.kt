package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 31.4: the automatic tray choice is made on the document's needs and the printer's reported facts, and the
 * reason it chose is the one that gets shown - not only the id of the tray it picked.
 *
 * Reach: PrintDecisionEngine.chooseTray (:574) is called from decide, its reasons land in TrayDecision.reasons and
 * the first two of them go into PrintDecision.explanation (:245-246), which is the list the screen renders; the
 * choice itself is written into the facts the plan record carries ("chosenTray=", :683).
 *
 * What this does NOT cover: the tray the printer actually fed. It proves the decision and the words shown for it.
 */
class Row31_4TrayChoiceShowsItsReasonTest {

    private fun printer(trays: List<ReportedTray>) = PrinterSnapshot(
        printerId = "p1",
        displayName = "P1",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = trays,
        supportedMediaSizes = listOf("A4", "A5"),
        supportedMediaTypes = listOf("plain"),
        supportsColor = false,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    private fun tray(id: String, name: String, size: String?, type: String?, level: Int?) =
        ReportedTray(id, name, size, type, level, true, "SNMP", 5)

    /**
     * Mutation that must make it fail: empty TrayDecision.reasons in chooseTray, or stop copying them into
     * PrintDecision.explanation. The tray is still chosen, so only the reason assertions go red - which is the
     * point of the row.
     */
    @Test
    fun theChosenTrayAndTheReasonForItAreBothStated() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 4, mediaSize = "A4", mediaType = "plain"),
            listOf(printer(listOf(tray("t1", "Tray 1", "A4", "plain", 20), tray("t2", "Tray 2", "A4", "plain", 80))))
        )
        // Both fit; the fuller one wins.
        assertEquals("t2", decision.tray.trayId)
        val match = decision.tray.reasons.first { it.code == "TRAY_MATCH" }
        assertTrue(match.textAr, match.textAr.contains("Tray 2"))
        assertTrue(match.textAr, match.textAr.contains("A4"))
        assertTrue(match.textAr, match.textAr.contains("plain"))
        assertTrue(decision.tray.reasons.any { it.code == "TRAY_LEVEL" })
        // The shown explanation names the tray and carries the reason, so the user reads why.
        assertTrue(decision.explanation.toString(), decision.explanation.any { it.contains("الدرج: Tray 2") })
        assertTrue(decision.explanation.toString(), decision.explanation.any { it.contains("Tray 2: مقاس A4") })
        // And the facts the plan is recorded on carry the choice itself.
        assertTrue(decision.snapshotFacts.toString(), decision.snapshotFacts.any { it == "chosenTray=t2" })
    }

    /**
     * A matching tray the printer reports as empty is never chosen, and the reason says which one was passed over.
     * Mutation that must make it fail: drop the empty-tray filter in chooseTray.
     */
    @Test
    fun anEmptyMatchingTrayIsPassedOverAndTheReasonSaysWhich() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 4, mediaSize = "A4"),
            listOf(printer(listOf(tray("t1", "Tray 1", "A4", "plain", 0), tray("t2", "Tray 2", "A4", "plain", 50))))
        )
        assertEquals("t2", decision.tray.trayId)
        val empty = decision.tray.reasons.first { it.code == "TRAY_EMPTY" }
        assertTrue(empty.textAr, empty.textAr.contains("Tray 1"))
        assertTrue(empty.textAr, empty.textAr.contains("فارغ"))
    }

    /**
     * No tray fits: nothing is chosen, and the reason names what the printer did declare instead of a bare
     * "no tray".
     * Mutation that must make it fail: return a tray anyway, or a reason with no declared sizes in it.
     */
    @Test
    fun noMatchingTrayIsNotChosenAndTheReasonListsWhatWasDeclared() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, mediaSize = "A5"),
            listOf(printer(listOf(tray("t1", "Tray 1", "A4", "plain", 60))))
        )
        assertNull(decision.tray.trayId)
        // Nothing was chosen, so there is no chosen-tray reason to carry it: the engine puts this one in
        // the decision's warning, and the explanation renders that warning under "لم يُحدَّد درج". The
        // reason is still the one the user reads, which is what the row is about.
        val reason = decision.tray.warning
        assertNotNull("no tray was chosen, so the reason must be the warning", reason)
        assertEquals("NO_MATCHING_TRAY", reason!!.code)
        assertTrue(reason.textAr, reason.textAr.contains("Tray 1: A4"))
        assertTrue(
            decision.explanation.toString(),
            decision.explanation.any { it.contains("لم يُحدَّد درج") && it.contains(reason.textAr) }
        )
        assertTrue(decision.snapshotFacts.any { it == "chosenTray=none" })
    }
}
