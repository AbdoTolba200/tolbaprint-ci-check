package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintDecisionEngine
import com.mtolba.printerhubpro.printing.PrinterSnapshot
import com.mtolba.printerhubpro.printing.ReportedTray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 38.3 Capability Matching: a printer that lacks a mandatory capability is excluded, the
 * qualified ones are ranked, and the result is explained.
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row38_3CapabilityMatchingTest {

    private val a4 = "iso_a4_210x297mm"
    private fun printer(id: String, color: Boolean?, queued: Int = 0) = PrinterSnapshot(
        printerId = id, displayName = id, protocol = "IPP", reachable = true, operationalState = "IDLE",
        trays = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaSize = a4, levelPercent = 80, ready = true)),
        supportedMediaSizes = listOf(a4), supportsColor = color, supportsDuplex = true, queuedJobs = queued
    )

    private val needs = JobNeeds(pages = 4, copies = 1, colorContent = true, mediaSize = a4)

    @Test
    fun aPrinterThatCannotDoColourIsExcludedWithItsReason() {
        val d = PrintDecisionEngine.decide(needs, listOf(printer("mono", false), printer("colour", true)))
        val rejected = d.rejected.single()
        assertEquals("mono", rejected.printerId)
        assertTrue(rejected.blockers.any { it.code == "COLOR_UNSUPPORTED" })
        assertTrue(d.eligible.none { it.printerId == "mono" })
        assertEquals("colour", d.chosenPrinterId)
    }

    @Test
    fun qualifiedPrintersAreRankedBestFirstAndTheResultIsExplained() {
        val d = PrintDecisionEngine.decide(needs, listOf(printer("busyColour", true, queued = 5), printer("idleColour", true)))
        assertEquals(2, d.eligible.size)
        assertEquals(d.eligible.sortedByDescending { it.score }.map { it.printerId }, d.eligible.map { it.printerId })
        assertTrue(d.explanation.isNotEmpty())
    }
}
