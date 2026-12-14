package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Row 34.26 / 32.3 invariant: the margin the USER asked for and the margin the CONTENT needs are two
 * different facts, and only the second may refuse a job.
 *
 * MarginPolicy clamps a user's request to the printer's advertised minimum and reports both numbers.
 * PrintDecisionEngine refuses with MARGIN_UNSUPPORTED only for JobNeeds.marginsMm, the margin the
 * content cannot print inside. They are compatible only while nothing copies the user's request into
 * needs.marginsMm. If something does, a margin the app clamped and could honour is refused instead, and
 * the user is told no for something the app could have done.
 *
 * The pair below makes that legible: the same printer and the same 2 mm, once as a user request (honoured
 * by clamping, printer kept) and once as a content requirement (refused).
 *
 * Seam: PrintDecisionEngine.decide takes a PrinterSnapshot with minMarginMm and a JobNeeds, so no printer
 * is needed. AreaCLayoutRowsTest "row 32-3 a margin below the printer's reported minimum is refused"
 * already proves the refusal on its own. It does not show that the same printer is kept when the margin is
 * only a user request, and it does not tie the refusal to the clamp's numbers.
 */
class Row34_26MarginSeparationTest {
    /** Resets the engine's rule before and after every test, so a lost finally cannot leak a stub. */
    @get:Rule
    val marginRule = MarginRuleStub()


    private val printerMinMarginMm = 5
    private val userRequestedMm = 2

    private fun printer() = PrinterSnapshot(
        printerId = "a",
        displayName = "Printer a",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60, true)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        minMarginMm = printerMinMarginMm,
        marginValues = MarginValues.everywhere(listOf(printerMinMarginMm * 100))
    )

    private val needsWithoutContentMargin = JobNeeds(pages = 3, mediaSize = "iso_a4_210x297mm")

    /**
     * Fails at PrintDecisionEngine.kt:302-307 if the engine starts refusing on anything but
     * needs.marginsMm: for example if it read a user-requested margin from somewhere else, or applied
     * the printer minimum without a needed margin. The clamp is asserted first so the case is the real
     * one: a request the printer cannot honour in full (2 mm against a 5 mm minimum).
     */
    @Test
    fun `a user margin the printer cannot honour in full is clamped and the printer is kept`() {
        // The rule is the engine's, so its answer is stubbed here: what this test proves is that the
        // engine's clamp and the engine's own decision agree about the same printer, not what the
        // clamp computes (that is row34_26_* in the Rust suite).
        val previousRule = MarginPolicy.marginRule
        MarginPolicy.marginRule = MarginRule { _, _, _, _, _ ->
            RustNetBridge.MarginResolution(
                top = printerMinMarginMm * 100,
                bottom = printerMinMarginMm * 100,
                left = printerMinMarginMm * 100,
                right = printerMinMarginMm * 100,
                moved = MarginValues.EDGES.map {
                    RustNetBridge.MovedMarginEdge(it, userRequestedMm * 100, printerMinMarginMm * 100)
                },
                sentence = "The printer was told $printerMinMarginMm mm on the top margin.",
                refusal = ""
            )
        }
        val choice = try {
            MarginPolicy.resolveIpp(
                requestedHundredths = userRequestedMm * 100,
                advertised = MarginValues.everywhere(listOf(printerMinMarginMm * 100))
            )
        } finally {
            MarginPolicy.marginRule = previousRule
        }
        assertTrue("the user's 2 mm must be clamped for this to be the case", choice.clamped)
        assertEquals(userRequestedMm, choice.requestedMm)
        assertEquals(printerMinMarginMm, choice.appliedMm)

        assertNull(needsWithoutContentMargin.marginsMm)
        val decision = PrintDecisionEngine.decide(needsWithoutContentMargin, listOf(printer()))

        assertEquals("a", decision.chosenPrinterId)
        assertTrue(decision.rejected.isEmpty())
        assertTrue(
            "no margin refusal anywhere: ${decision.rejected.flatMap { it.blockers }.map { it.code }}",
            decision.rejected.flatMap { it.blockers }.none { it.code == "MARGIN_UNSUPPORTED" }
        )
        assertTrue(decision.warnings.none { it.code == "MARGIN_UNSUPPORTED" })
    }

    /**
     * Fails at PrintDecisionEngine.kt:302-307 if the content requirement stops refusing. Same printer,
     * same 2 mm, now as needs.marginsMm: the engine refuses, because content that needs 2 mm cannot be
     * printed inside the printer's 5 mm. This is exactly what would happen to the clamped user request
     * above if it were ever wired into this field.
     */
    @Test
    fun `the same two millimetres as a content requirement is refused`() {
        val decision = PrintDecisionEngine.decide(
            needsWithoutContentMargin.copy(marginsMm = userRequestedMm),
            listOf(printer())
        )

        assertNull(decision.chosenPrinterId)
        val blockers = decision.rejected.single().blockers
        assertTrue(blockers.any { it.code == "MARGIN_UNSUPPORTED" })
    }
}
