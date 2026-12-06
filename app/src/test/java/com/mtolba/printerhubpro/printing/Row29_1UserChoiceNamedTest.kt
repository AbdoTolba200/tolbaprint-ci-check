package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 29.1, second sentence: a printer the user tapped is honoured when it is still eligible, is never
 * swapped for the evaluation's favourite, and a difference is reported as a warning naming both.
 *
 * PrintOrchestratorTest ("a valid user choice is kept and the difference is stated") checks the code
 * USER_CHOICE_DIFFERS exists. It does not read the warning, so a message that named neither printer,
 * or only one, passed.
 */
class Row29_1UserChoiceNamedTest {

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

    private val printers = listOf(
        printer("a", 5, "IPPS"),   // the evaluation's favourite
        printer("b", 400, "LPD")   // eligible, ranks second
    )
    private val needs = JobNeeds(pages = 2, mediaSize = "A4")

    /**
     * Fails at PrintOrchestrator.kt:80 and :122 if the user's tap is replaced by the favourite (chosen id
     * would be "a" and selection would not be USER_CHOICE), and at :81-87 if the warning stops naming
     * the printer the user picked ("Printer b") or the one the evaluation preferred ("Printer a").
     */
    @Test
    fun `an eligible printer the user tapped is kept and the warning names both`() {
        val plan = PrintOrchestrator.plan(needs, printers, userChosenPrinterId = "b")

        assertTrue("b must be eligible for this to be the honoured-choice case", plan.ranked.any { it.printerId == "b" })
        assertEquals("a", plan.ranked.first().printerId)
        assertEquals(PrintOrchestrator.Selection.USER_CHOICE, plan.selection)
        assertEquals("b", plan.decision.chosenPrinterId)

        val warning = plan.warnings.firstOrNull { it.code == "USER_CHOICE_DIFFERS" }
        assertTrue("expected USER_CHOICE_DIFFERS in ${plan.warnings.map { it.code }}", warning != null)
        assertTrue(warning!!.textAr, warning.textAr.contains("Printer b"))
        assertTrue(warning.textAr, warning.textAr.contains("Printer a"))
    }

    /**
     * Control: tapping the favourite itself is no difference, so no warning. Fails at :81 if the
     * warning fires whenever a user choice exists, which would make the test above prove nothing.
     */
    @Test
    fun `choosing the favourite raises no difference warning`() {
        val plan = PrintOrchestrator.plan(needs, printers, userChosenPrinterId = "a")
        assertEquals(PrintOrchestrator.Selection.USER_CHOICE, plan.selection)
        assertEquals("a", plan.decision.chosenPrinterId)
        assertTrue(plan.warnings.none { it.code == "USER_CHOICE_DIFFERS" })
    }
}
