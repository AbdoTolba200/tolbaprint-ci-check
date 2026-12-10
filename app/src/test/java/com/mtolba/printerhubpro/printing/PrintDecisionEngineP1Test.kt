package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 7a P1 regressions: size spelling, empty tray, paper-out hard stops, severity, confidence. */
class PrintDecisionEngineP1Test {

    private fun printer(
        id: String = "p1",
        reasons: List<String> = emptyList(),
        sizes: List<String>? = listOf("iso_a4_210x297mm", "na_letter_8.5x11in"),
        trays: List<ReportedTray> = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        finishings: List<String>? = null
    ) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        stateReasons = reasons,
        trays = trays,
        supportedMediaSizes = sizes,
        supportedMediaTypes = listOf("stationery"),
        supportedFinishings = finishings,
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    /**
     * 2.4 Capability Detection / 34.11: a finishing the job needs is a hard constraint, but only
     * against a printer that reported its finishings. A printer that reported some and not this one
     * is refused; a printer that reported none is unknown, which is a warning and never a refusal.
     */
    @Test
    fun `a stapling job is refused only by a printer that reported no staple`() {
        val needs = JobNeeds(pages = 2, mediaSize = "A4", finishing = "staple")

        val reported = PrintDecisionEngine.decide(needs, listOf(printer(finishings = listOf("staple", "punch"))))
        assertEquals("p1", reported.chosenPrinterId)
        assertFalse(reported.warnings.any { it.code == "FINISHING_UNSUPPORTED" })

        val refuses = PrintDecisionEngine.decide(needs, listOf(printer(finishings = listOf("punch"))))
        assertEquals(null, refuses.chosenPrinterId)
        assertTrue(refuses.rejected.single().blockers.any { it.code == "FINISHING_UNSUPPORTED" })

        val silent = PrintDecisionEngine.decide(needs, listOf(printer(finishings = null)))
        assertEquals("p1", silent.chosenPrinterId)
        assertTrue(silent.warnings.any { it.code == "FINISHING_UNCONFIRMED" })
    }

    @Test
    fun `A4 against ipp keyword is not rejected`() {
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 2, mediaSize = "A4"), listOf(printer()))
        assertEquals("p1", d.chosenPrinterId)
        assertTrue(d.rejected.isEmpty())
        assertFalse(d.warnings.any { it.code == "SIZE_UNSUPPORTED" })
    }

    @Test
    fun `a size the printer really lacks is still rejected`() {
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 2, mediaSize = "A3"), listOf(printer()))
        assertEquals(null, d.chosenPrinterId)
        assertTrue(d.rejected.single().blockers.any { it.code == "SIZE_UNSUPPORTED" })
    }

    @Test
    fun `empty tray is never chosen and says why`() {
        val trays = listOf(
            ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 0),
            ReportedTray("t2", "Tray 2", "iso_a4_210x297mm", "stationery", 40)
        )
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 1, mediaSize = "A4"), listOf(printer(trays = trays)))
        assertEquals("t2", d.tray.trayId)
        assertTrue(d.tray.reasons.any { it.code == "TRAY_EMPTY" })
    }

    @Test
    fun `only empty trays means no tray and a tray-empty reason`() {
        val trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 0))
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 1, mediaSize = "A4"), listOf(printer(trays = trays)))
        assertEquals(null, d.tray.trayId)
        assertTrue(d.tray.warning?.code == "TRAY_EMPTY")
    }

    @Test
    fun `paper out blocks the printer`() {
        listOf("paper_out", "no_paper", "media-empty", "paper-empty", "out-of-paper").forEach { reason ->
            val d = PrintDecisionEngine.decide(JobNeeds(pages = 1), listOf(printer(reasons = listOf(reason))))
            assertEquals("$reason must block", null, d.chosenPrinterId)
        }
    }

    @Test
    fun `an empty bypass tray warning does not block a printer that has paper`() {
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 1),
            listOf(printer(reasons = listOf("media-empty-warning")))
        )
        assertEquals("p1", d.chosenPrinterId)
    }

    @Test
    fun `error severity still blocks`() {
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 1), listOf(printer(reasons = listOf("media-empty-error"))))
        assertEquals(null, d.chosenPrinterId)
    }

    @Test
    fun `confidence is never confirmed when everything is printer-reported`() {
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 2, mediaSize = "A4"), listOf(printer()))
        assertNotNull(d.chosenPrinterId)
        assertEquals(FactConfidence.REPORTED, d.confidence)
    }
}
