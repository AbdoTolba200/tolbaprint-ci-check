package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rows 32.2 (per-page orientation) and 32.3 (margins and scaling). Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class AreaCLayoutRowsTest {

    private fun printer(id: String, scalings: Set<String>? = null, minMargin: Int? = null) = PrinterSnapshot(
        printerId = id, displayName = "P$id", protocol = "IPP", reachable = true, operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60, true)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"), supportedMediaTypes = listOf("stationery"),
        supportsColor = true, supportsDuplex = true, queuedJobs = 0, stateSource = "ipp", capabilitySource = "ipp",
        supportedScalings = scalings, minMarginMm = minMargin
    )

    private val base = DocumentFacts(totalPages = 3, pageSizes = listOf("A4"), colourPages = 0)

    @Test
    fun `row 32-2 orientation is kept per page and mixed orientation is not collapsed to one`() {
        val r = DocumentJobPlanner.requirementsOf(base.copy(pageOrientations = listOf("portrait", "Landscape", "portrait")))
        assertEquals(listOf("portrait", "landscape", "portrait"), r.jobNeeds.pageOrientations)
        assertNull(r.jobNeeds.orientation)
        assertFalse("orientation" in r.unknownFromFile)
    }

    @Test
    fun `row 32-2 one orientation for every page gives that orientation, and unread stays unknown`() {
        val same = DocumentJobPlanner.requirementsOf(base.copy(pageOrientations = listOf("landscape", "landscape", "landscape")))
        assertEquals("landscape", same.jobNeeds.orientation)
        val unread = DocumentJobPlanner.requirementsOf(base)
        assertNull(unread.jobNeeds.orientation)
        assertTrue(unread.jobNeeds.pageOrientations.isEmpty())
        assertTrue("orientation" in unread.unknownFromFile)
    }

    @Test
    fun `row 32-3 margins and scaling chosen by the user reach the needs and leave the question list`() {
        val r = DocumentJobPlanner.requirementsOf(base.copy(contentMarginsMm = 10, scaling = "Fit"))
        assertEquals(10, r.jobNeeds.marginsMm)
        assertEquals("fit", r.jobNeeds.scaling)
        assertFalse("margins" in r.needsUserChoice)
        assertFalse("scaling" in r.needsUserChoice)
        val none = DocumentJobPlanner.requirementsOf(base)
        assertNull(none.jobNeeds.marginsMm)
        assertNull(none.jobNeeds.scaling)
        assertTrue("margins" in none.needsUserChoice && "scaling" in none.needsUserChoice)
    }

    @Test
    fun `row 32-3 a custom scale without a usable percentage is still a question, never a default`() {
        val r = DocumentJobPlanner.requirementsOf(base.copy(scaling = "custom"))
        assertNull(r.jobNeeds.scaling)
        assertNull(r.jobNeeds.scalingPercent)
        assertTrue("scaling" in r.needsUserChoice)
        val ok = DocumentJobPlanner.requirementsOf(base.copy(scaling = "custom", scalingPercent = 80))
        assertEquals("custom", ok.jobNeeds.scaling)
        assertEquals(80, ok.jobNeeds.scalingPercent)
        val zero = DocumentJobPlanner.requirementsOf(base.copy(scaling = "custom", scalingPercent = 0))
        assertNull(zero.jobNeeds.scaling)
    }

    @Test
    fun `row 32-3 a printer that reported it cannot scale this way is refused, not approximated`() {
        val needs = JobNeeds(pages = 3, mediaSize = "iso_a4_210x297mm", scaling = "custom", scalingPercent = 80)
        val d = PrintDecisionEngine.decide(needs, listOf(printer("a", scalings = setOf("fit", "actual"))))
        assertNull(d.chosenPrinterId)
        assertTrue(d.rejected.single().blockers.any { it.code == "SCALING_UNSUPPORTED" })
    }

    @Test
    fun `row 32-3 a margin below the printer's reported minimum is refused`() {
        val needs = JobNeeds(pages = 3, mediaSize = "iso_a4_210x297mm", marginsMm = 2)
        val d = PrintDecisionEngine.decide(needs, listOf(printer("a", minMargin = 5)))
        assertNull(d.chosenPrinterId)
        assertTrue(d.rejected.single().blockers.any { it.code == "MARGIN_UNSUPPORTED" })
        val fine = PrintDecisionEngine.decide(needs.copy(marginsMm = 5), listOf(printer("a", minMargin = 5)))
        assertEquals("a", fine.chosenPrinterId)
    }

    @Test
    fun `row 32-3 a printer that reported nothing is kept and the gap is a warning`() {
        val needs = JobNeeds(pages = 3, mediaSize = "iso_a4_210x297mm", scaling = "fit", marginsMm = 3)
        val d = PrintDecisionEngine.decide(needs, listOf(printer("a")))
        assertEquals("a", d.chosenPrinterId)
        val codes = d.warnings.map { it.code }
        assertTrue("SCALING_UNCONFIRMED" in codes)
        assertTrue("MARGIN_UNCONFIRMED" in codes)
    }
}
