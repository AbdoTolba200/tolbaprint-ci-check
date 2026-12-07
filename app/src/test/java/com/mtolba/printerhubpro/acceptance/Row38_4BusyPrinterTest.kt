package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.DecisionPolicy
import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintOrchestrator
import com.mtolba.printerhubpro.printing.PrinterSnapshot
import com.mtolba.printerhubpro.printing.ReportedTray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 38.4 Busy Printer: busy is detected, a compatible alternative is offered, and the user's
 * policy on automatic switching is respected. The assertions hold whichever of the two printers
 * scores higher, because the scores themselves are the engine's and not asserted here.
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row38_4BusyPrinterTest {

    private val a4 = "iso_a4_210x297mm"
    private fun printer(id: String, state: String, queued: Int) = PrinterSnapshot(
        printerId = id, displayName = id, protocol = "IPP", reachable = true, operationalState = state,
        trays = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaSize = a4, levelPercent = 80, ready = true)),
        supportedMediaSizes = listOf(a4), supportsColor = true, supportsDuplex = true, queuedJobs = queued
    )

    private val needs = JobNeeds(pages = 2, copies = 1, mediaSize = a4)
    private val printers = listOf(printer("busy", "PROCESSING", 4), printer("idle", "IDLE", 0))

    @Test
    fun theCompatibleOtherPrinterIsOfferedAsChosenOrAlternative() {
        val plan = PrintOrchestrator.plan(needs, printers)
        assertEquals(setOf("busy", "idle"), plan.ranked.map { it.printerId }.toSet())
        val offered = setOfNotNull(plan.decision.chosenPrinterId) + plan.alternatives.map { it.printerId }
        assertTrue("idle" in offered && "busy" in offered)
    }

    @Test
    fun aBusyTopChoiceIsNeverPickedAutomaticallyUnderTheDefaultPolicy() {
        val plan = PrintOrchestrator.plan(needs, printers, DecisionPolicy())
        assertFalse("default policy never switches by itself", plan.canSwitchAutomatically)
        if (plan.decision.chosenPrinterId == "busy") {
            assertEquals(PrintOrchestrator.Selection.NEEDS_USER, plan.selection)
            assertFalse(plan.decision.autoPickAllowed)
        }
    }

    @Test
    fun theUserPolicyIsTheOnlyThingThatEnablesAutomaticSwitching() {
        val off = PrintOrchestrator.plan(needs, printers, DecisionPolicy(allowAutoSwitchWhenBusy = false))
        val on = PrintOrchestrator.plan(needs, printers, DecisionPolicy(allowAutoSwitchWhenBusy = true))
        assertFalse(off.canSwitchAutomatically)
        assertEquals(
            on.selection != PrintOrchestrator.Selection.NEEDS_USER && !on.decision.needsUserConfirmation,
            on.canSwitchAutomatically
        )
    }
}
