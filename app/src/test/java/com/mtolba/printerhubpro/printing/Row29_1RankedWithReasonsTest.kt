package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 29.1: the orchestrator ranks the eligible printers best first and explains every one that did
 * not win. Both halves are asserted on one plan with three printers handed in worst first, so a
 * missing sort cannot pass by luck of input order.
 *
 * Existing tests only ever had one alternative (AreaCDecisionRowsTest 29-9 and 30-8), which cannot
 * show an ordering and checks only that a reason is not blank.
 */
class Row29_1RankedWithReasonsTest {

    private fun printer(id: String, ageSeconds: Long, protocol: String) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = protocol,
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = ageSeconds
    )

    private fun plan() = PrintOrchestrator.plan(
        needs = JobNeeds(pages = 2, mediaSize = "A4"),
        printers = listOf(
            printer("worst", 400, "LPD"),
            printer("mid", 200, "IPP"),
            printer("best", 5, "IPPS")
        )
    )

    /**
     * Fails at PrintOrchestrator.kt:89 (ranked = decision.eligible), or at the sortedWith in
     * PrintDecisionEngine.kt:98, if the list stops being ordered by score, descending: the input is
     * worst first, so an unsorted list starts with "worst".
     */
    @Test
    fun `the ranked list is ordered best first by score`() {
        val plan = plan()
        assertEquals(3, plan.ranked.size)
        assertEquals("best", plan.ranked.first().printerId)
        assertEquals("worst", plan.ranked.last().printerId)
        plan.ranked.zipWithNext().forEach { (a, b) ->
            assertTrue("${a.printerId} (${a.score}) must not score below ${b.printerId} (${b.score})", a.score >= b.score)
        }
        assertTrue(plan.ranked.first().score > plan.ranked.last().score)
        assertEquals("the chosen printer is the top of the ranking", "best", plan.decision.chosenPrinterId)
    }

    /**
     * Fails at PrintOrchestrator.kt:90 (alternatives = ranked.drop(1)) if the winner is listed among its
     * own alternatives or one is dropped, and at :95 (whyNotChosen) if the reason stops being taken from
     * the evaluation. The fallback text at :95 would still be non-blank, so the reason is also compared
     * with the evaluation's first reason.
     */
    @Test
    fun `every alternative carries a reason that is not blank`() {
        val plan = plan()
        assertEquals(listOf("mid", "worst"), plan.alternatives.map { it.printerId })
        plan.alternatives.forEachIndexed { i, alt ->
            assertTrue("alternative ${alt.printerId} has a blank reason", alt.whyNotChosen.isNotBlank())
            val evaluation = plan.ranked[i + 1]
            assertEquals(evaluation.printerId, alt.printerId)
            assertEquals(evaluation.score, alt.score, 0.0)
            val firstReason = evaluation.reasons.firstOrNull()
            assertNotNull("evaluation of ${alt.printerId} has no reasons", firstReason)
            assertEquals(firstReason!!.textAr, alt.whyNotChosen)
        }
    }
}
