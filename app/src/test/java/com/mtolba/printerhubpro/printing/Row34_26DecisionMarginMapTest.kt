package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Spec 34.26: the margin as the decision reports it to the screen.
 *
 * The three rules this file holds, one test each:
 * 1. absent is not zero - a user who asked for nothing gets nulls and an empty note, while an
 *    explicit 0 is carried as a real request;
 * 2. the limit source says where the LIMIT came from and never who chose the value - the user
 *    chooses on every path, so PRINTER_ADVERTISED describes the bound, not the author;
 * 3. a clamped margin is reported, never refused: asking for 2 mm on a printer that advertises a
 *    5 mm minimum yields applied 5 with both numbers in the note, and produces no blocker at all.
 */
class Row34_26DecisionMarginMapTest {
    /** Resets the engine's rule before and after every test, so a lost finally cannot leak a stub. */
    @get:Rule
    val marginRule = MarginRuleStub()


    private fun printer(id: String = "p1", protocol: String = "IPP", minMargin: Int? = null) = PrinterSnapshot(
        printerId = id, displayName = "P$id", protocol = protocol, reachable = true, operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60, true)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"), supportedMediaTypes = listOf("stationery"),
        supportsColor = true, supportsDuplex = true, queuedJobs = 0, stateSource = "ipp", capabilitySource = "ipp",
        minMarginMm = minMargin,
        // 34.26: the set the user's own choice is made from, in hundredths. A printer that states a
        // 5 mm margin states it as the only value it offers.
        marginValues = minMargin?.let { MarginValues.everywhere(listOf(it * 100)) }
    )

    @Test
    fun `asking for nothing reports nothing, and asking for zero is clamped like any other request`() {
        val nothing = PrintDecisionEngine.decide(JobNeeds(pages = 3), listOf(printer(minMargin = 5)))
        assertNull(nothing.requestedMarginMm)
        assertNull(nothing.appliedMarginMm)
        assertNull(nothing.marginLimitSource)
        assertFalse(nothing.marginClamped)
        assertEquals("", nothing.marginNote)

        // Zero is a real request, not a missing value - and on a printer that advertises a 5 mm minimum
        // it is clamped like any other request below that minimum: asked 0, applied 5, both reported.
        // This case previously expected 0 applied and no clamp, which was the test being wrong, not the
        // policy: a printer that says it cannot print closer than 5 mm does not print at 0 because the
        // user asked for it.
        // A margin request reaches the engine's rule, which is stubbed here to the answer that printer
        // gives: 5 mm on every edge, moved from what was asked.
        marginRule.answer(MarginRuleStub.movedTo(sent = 500, requested = 200))
        val zero = PrintDecisionEngine.decide(JobNeeds(pages = 3), listOf(printer(minMargin = 5)), requestedMarginMm = 0)
        assertEquals(0, zero.requestedMarginMm)
        assertEquals(5, zero.appliedMarginMm)
        assertEquals(MarginLimitSource.PRINTER_ADVERTISED.name, zero.marginLimitSource)
        assertTrue(zero.marginClamped)
        // Still never a refusal: the printer stays chosen and the job is not blocked.
        assertTrue(zero.eligible.isNotEmpty())
    }

    @Test
    fun `a margin below the advertised minimum is clamped and both numbers are reported`() {
        marginRule.answer(MarginRuleStub.movedTo(sent = 500, requested = 200))
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 3), listOf(printer(minMargin = 5)), requestedMarginMm = 2)

        assertEquals(2, decision.requestedMarginMm)
        assertEquals(5, decision.appliedMarginMm)
        assertTrue(decision.marginClamped)
        assertEquals(MarginLimitSource.PRINTER_ADVERTISED.name, decision.marginLimitSource)
        // The user must see which number they got, not the one they typed echoed back.
        assertTrue(decision.marginNote.contains("5"))
        assertTrue(decision.marginNote.contains("2"))
        // The same rule in the other language: the screen renders whichever matches the locale, and
        // the host produces both, so nothing in Dart has to know what a clamped margin means.
        assertTrue(decision.marginNoteEn.contains("5"))
        assertTrue(decision.marginNoteEn.contains("2"))
        assertTrue(decision.marginNoteEn.contains("printer"))
        // And the clamp is never a refusal: the decision has no blocker for it.
        assertTrue(
            "a clamped margin must not be reported as unsupported",
            decision.rejected.none { evaluation -> evaluation.blockers.any { it.code == "MARGIN_UNSUPPORTED" } }
        )
    }

    @Test
    fun `a printer that advertised no minimum leaves the app's choice behind the number`() {
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 3), listOf(printer(minMargin = null)), requestedMarginMm = 10)

        assertEquals(10, decision.appliedMarginMm)
        assertFalse(decision.marginClamped)
        assertEquals(MarginLimitSource.APP_CHOSEN.name, decision.marginLimitSource)
    }

    @Test
    fun `a path that cannot carry a margin says so instead of showing a dead control`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 3),
            listOf(printer(protocol = "RAW", minMargin = null)),
            requestedMarginMm = 10
        )

        assertEquals(MarginLimitSource.PATH_CANNOT_CARRY.name, decision.marginLimitSource)
        assertEquals(0, decision.appliedMarginMm)
        assertEquals(MarginPolicy.NOT_AVAILABLE_NOTE, decision.marginNote)
    }
}
