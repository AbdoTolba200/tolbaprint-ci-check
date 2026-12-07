package com.mtolba.printerhubpro.printing

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Row 50.13, the third clause: a cancel inside the undo window leaves one line in the submit's journey.
 *
 * The other two clauses were already true - the compare-and-set gate in UndoHoldRegistry means a cancel
 * that wins submits nothing, and recordCancelledHold writes the CANCELED row - and neither of them leaves
 * a journey line, so a reader following one id saw a submit that stopped and no reason why.
 *
 * What these tests can fail on: a line written under a new id instead of the submit's (the first case),
 * the wrong step or outcome word (first case), a line written for an id the rest of the flow would refuse
 * (second case), and a second line for one cancel (first case counts them).
 */
class UndoCancelJourneyTest {

    private val written = mutableListOf<String>()
    private val original = PrintJourney.writer

    @Before
    fun capture() {
        PrintJourney.clear()
        PrintJourney.writer = { line -> written.add(line) }
    }

    @After
    fun restore() {
        PrintJourney.writer = original
        PrintJourney.clear()
    }

    @Test
    fun `a cancel inside the window writes one line in the submit's own journey`() {
        val line = UndoCancelJourney.record("j-abc123", "prn-1", "HOLD_j-abc123")!!

        assertEquals(1, written.size)
        assertEquals(line, written.single())
        assertTrue(line, line.startsWith("journey=j-abc123 "))
        assertTrue(line, line.contains("step=UI_RESPONSE"))
        assertTrue(line, line.contains("outcome=cancelled_in_undo_window"))
        assertTrue(line, line.contains("printer=prn-1"))
        assertTrue(line, line.contains("detail=hold=HOLD_j-abc123; nothing submitted, no bytes reached the printer"))
    }

    @Test
    fun `an id the flow would refuse writes no line rather than an invented one`() {
        assertNull(UndoCancelJourney.record("not a trace id", "prn-1", "HOLD_x"))
        assertNull(UndoCancelJourney.record(null, "prn-1", "HOLD_x"))
        assertNull(UndoCancelJourney.record("", "prn-1", "HOLD_x"))
        assertTrue(written.toString(), written.isEmpty())
        assertTrue(PrintJourney.recent().isEmpty())
    }
}
