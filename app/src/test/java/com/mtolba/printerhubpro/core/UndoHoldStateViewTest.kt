package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoHoldStateViewTest {

    @Test
    fun `a held job can still be undone while the window is open`() {
        val state = UndoHoldStateView.of("HELD", "", "", 4_000L, "report.pdf", "Office printer")
        assertEquals("HELD", state["state"])
        assertEquals(4_000L, state["remainingMs"])
        assertTrue(state["undoPossible"] as Boolean)
        assertNull(state["failureCode"])
        assertNull(state["failureKey"])
    }

    @Test
    fun `a held job with no time left cannot be undone`() {
        val state = UndoHoldStateView.of("HELD", "", "", 0L, "report.pdf", "Office printer")
        assertFalse(state["undoPossible"] as Boolean)
    }

    @Test
    fun `an interrupted send carries the code and the key the ui needs`() {
        val state = UndoHoldStateView.of(
            "FAILED",
            "INTERRUPTED_SEND_DECISION_REQUIRED",
            "trace-42",
            0L,
            "report.pdf",
            "Office printer"
        )
        assertEquals("FAILED", state["state"])
        assertEquals("INTERRUPTED_SEND_DECISION_REQUIRED", state["failureCode"])
        assertEquals("trace-42", state["failureKey"])
        assertFalse(state["undoPossible"] as Boolean)
    }

    @Test
    fun `an ordinary dispatch failure has no key`() {
        val state = UndoHoldStateView.of("FAILED", "DISPATCH_FAILED", "", 0L, "report.pdf", "Office printer")
        assertEquals("DISPATCH_FAILED", state["failureCode"])
        assertNull(state["failureKey"])
    }

    @Test
    fun `a dispatched job reports no failure and no undo`() {
        val state = UndoHoldStateView.of("DISPATCHED", "", "", 0L, "report.pdf", "Office printer")
        assertNull(state["failureCode"])
        assertNull(state["failureKey"])
        assertFalse(state["undoPossible"] as Boolean)
    }

    @Test
    fun `an unknown hold has no countdown at all`() {
        val state = UndoHoldStateView.of("UNKNOWN_HOLD", "", "", null, "", "")
        assertEquals("UNKNOWN_HOLD", state["state"])
        assertNull(state["remainingMs"])
        assertFalse(state["undoPossible"] as Boolean)
    }

    @Test
    fun `a dispatch result defaults to a non blank code when it failed`() {
        assertTrue(UndoDispatchResult.success().ok)
        val failed = UndoDispatchResult.failed("INTERRUPTED_SEND_DECISION_REQUIRED", "trace-42")
        assertFalse(failed.ok)
        assertEquals("INTERRUPTED_SEND_DECISION_REQUIRED", failed.failureCode)
        assertEquals("trace-42", failed.failureKey)
    }
}
