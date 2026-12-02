package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §29 and §30: the plan, the choice, and the override, with the reasons kept. */
class PrintOrchestratorTest {

    private fun printer(
        id: String,
        reasons: List<String> = emptyList(),
        isDefault: Boolean = false,
        ageSeconds: Long = 5,
        protocol: String = "IPP",
        color: Boolean? = true
    ) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = protocol,
        reachable = true,
        operationalState = "IDLE",
        stateReasons = reasons,
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = color,
        supportsDuplex = true,
        queuedJobs = 0,
        isDefault = isDefault,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = ageSeconds
    )

    @Test
    fun `the default printer is not used when it cannot print`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = listOf(printer("a", reasons = listOf("media-jam"), isDefault = true), printer("b"))
        )
        assertEquals("b", plan.decision.chosenPrinterId)
        assertTrue(plan.decision.rejected.any { it.printerId == "a" })
    }

    @Test
    fun `two printers that score the same need the user`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = listOf(printer("a"), printer("b"))
        )
        assertEquals(PrintOrchestrator.Selection.NEEDS_USER, plan.selection)
        assertEquals(2, plan.ranked.size)
        assertEquals(1, plan.alternatives.size)
    }

    @Test
    fun `a clear winner is selected automatically`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = listOf(
                printer("a", isDefault = true, ageSeconds = 5, protocol = "IPPS"),
                printer("b", ageSeconds = 400, protocol = "LPD")
            )
        )
        assertEquals("a", plan.decision.chosenPrinterId)
        assertEquals(PrintOrchestrator.Selection.AUTO_CLEAR_WINNER, plan.selection)
    }

    @Test
    fun `a valid user choice is kept and the difference is stated`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = listOf(
                printer("a", isDefault = true, ageSeconds = 5, protocol = "IPPS"),
                printer("b", ageSeconds = 400, protocol = "LPD")
            ),
            userChosenPrinterId = "b"
        )
        assertEquals(PrintOrchestrator.Selection.USER_CHOICE, plan.selection)
        assertEquals("b", plan.decision.chosenPrinterId)
        assertTrue(plan.warnings.any { it.code == "USER_CHOICE_DIFFERS" })
    }

    @Test
    fun `an invalid user choice is never swapped silently`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = listOf(printer("a", reasons = listOf("media-jam")), printer("b")),
            userChosenPrinterId = "a"
        )
        assertEquals(PrintOrchestrator.Selection.NEEDS_USER, plan.selection)
        assertTrue(plan.warnings.any { it.code == "USER_CHOICE_INVALID" })
    }

    @Test
    fun `an override to an eligible printer is allowed`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = listOf(printer("a", isDefault = true, protocol = "IPPS"), printer("b", protocol = "LPD"))
        )
        val result = PrintOrchestrator.override(plan, "b")
        assertTrue(result.allowed)
        assertEquals("OVERRIDE_ACCEPTED", result.reason.code)
    }

    @Test
    fun `an override to a printer that failed the constraints is refused with the reason`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = listOf(printer("a", reasons = listOf("media-jam")), printer("b"))
        )
        val result = PrintOrchestrator.override(plan, "a")
        assertFalse(result.allowed)
        assertEquals("OVERRIDE_REFUSED", result.reason.code)
        assertTrue(result.reason.textAr.contains("انحشار") || result.reason.textAr.contains("حالة"))
    }

    @Test
    fun `the plan carries the facts and the ranking it was built on`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = listOf(printer("a", isDefault = true, protocol = "IPPS"), printer("b", protocol = "LPD"))
        )
        assertTrue(plan.record.any { it.startsWith("plan: needs(") })
        assertTrue(plan.record.any { it.contains("selection=") })
        assertTrue(plan.record.any { it.contains("confidence=") })
        assertTrue(plan.explanation.isNotEmpty())
    }

    @Test
    fun `switching automatically needs the user policy`() {
        val printers = listOf(
            printer("a", isDefault = true, protocol = "IPPS"),
            printer("b", protocol = "LPD", ageSeconds = 400)
        )
        val withoutPolicy = PrintOrchestrator.plan(JobNeeds(pages = 2, mediaSize = "A4"), printers)
        assertFalse(withoutPolicy.canSwitchAutomatically)

        val withPolicy = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = printers,
            policy = DecisionPolicy(allowAutoSwitchWhenBusy = true)
        )
        assertTrue(withPolicy.canSwitchAutomatically)
    }

    @Test
    fun `the plan carries a resource estimate for the chosen printer`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 50, mediaSize = "A4"),
            printers = listOf(printer("a")),
            printerModels = mapOf("a" to "Model X"),
            forecastAssumptions = PrintSupplyForecast.Assumptions(
                ratedYieldPages = 500,
                ratedYieldModel = "Model X",
                trayCapacitySheets = 500
            )
        )
        val resources = plan.resources
        assertNotNull(resources)
        assertEquals(FactConfidence.ESTIMATED, resources!!.supplies.single().confidence)
    }

    @Test
    fun `no eligible printer means the user decides`() {
        val plan = PrintOrchestrator.plan(
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            printers = listOf(printer("a", reasons = listOf("media-jam")))
        )
        assertNull(plan.decision.chosenPrinterId)
        assertEquals(PrintOrchestrator.Selection.NEEDS_USER, plan.selection)
        assertNull(plan.resources)
    }

    @Test
    fun `a pool keeps each member and its own blockers`() {
        val pool = PrintOrchestrator.pool(
            "office",
            listOf(printer("a", reasons = listOf("media-jam")), printer("b"))
        )
        val candidates = PrintOrchestrator.poolCandidates(pool, JobNeeds(pages = 2, mediaSize = "A4"))
        assertEquals(2, candidates.size)
        assertTrue(candidates.any { it.printerId == "a" && !it.eligible })
        assertTrue(candidates.any { it.printerId == "b" && it.eligible })
    }
}
