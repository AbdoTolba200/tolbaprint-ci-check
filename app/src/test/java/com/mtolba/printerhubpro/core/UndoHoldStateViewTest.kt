package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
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
    fun `an unknown hold has no countdown and no name`() {
        val state = UndoHoldStateView.of("UNKNOWN_HOLD", "", "", null, "", "")
        assertEquals("UNKNOWN_HOLD", state["state"])
        assertNull(state["remainingMs"])
        assertFalse(state["undoPossible"] as Boolean)
        // Null, not "": a Dart reader must not mistake this for a real hold with an empty label.
        assertNull(state["label"])
        assertNull(state["printerName"])
    }

    @Test
    fun `a finished dispatch is dispatched, with no failure carried`() {
        val finish = finishOf(UndoDispatchResult.success())
        assertEquals("DISPATCHED", finish.state)
        assertEquals("", finish.failureCode)
        assertEquals("", finish.failureKey)
    }

    @Test
    fun `a classified failure keeps its code and key`() {
        val finish = finishOf(UndoDispatchResult.failed("INTERRUPTED_SEND_DECISION_REQUIRED", "trace-42"))
        assertEquals("FAILED", finish.state)
        assertEquals("INTERRUPTED_SEND_DECISION_REQUIRED", finish.failureCode)
        assertEquals("trace-42", finish.failureKey)
    }

    @Test
    fun `a failure with a blank code becomes dispatch_failed, not an empty string`() {
        val finish = finishOf(UndoDispatchResult.failed(""))
        assertEquals("FAILED", finish.state)
        assertEquals(FlutterUiBridgeContract.ErrorCodes.DISPATCH_FAILED, finish.failureCode)
        assertEquals("", finish.failureKey)
    }

    @Test
    fun `a thrown dispatch fails without a key`() {
        val finish = finishForThrowable()
        assertEquals("FAILED", finish.state)
        assertEquals(FlutterUiBridgeContract.ErrorCodes.DISPATCH_FAILED, finish.failureCode)
        assertEquals("", finish.failureKey)
    }

    @Test
    fun `a dispatch result defaults to a non blank code when it failed`() {
        assertTrue(UndoDispatchResult.success().ok)
        val failed = UndoDispatchResult.failed("INTERRUPTED_SEND_DECISION_REQUIRED", "trace-42")
        assertFalse(failed.ok)
        assertEquals("INTERRUPTED_SEND_DECISION_REQUIRED", failed.failureCode)
        assertEquals("trace-42", failed.failureKey)
    }

    @Test
    fun `a failure sentence travels in its own field, never in the key`() {
        val sentence = "لم يوافق المستخدم على طباعة النص"
        val finish = finishOf(UndoDispatchResult.failed("DISPATCH_FAILED", message = sentence))
        assertEquals("FAILED", finish.state)
        assertEquals("", finish.failureKey)
        assertEquals(sentence, finish.failureMessage)
        val state = UndoHoldStateView.of(
            "FAILED", finish.failureCode, finish.failureKey, 0L, "report.pdf", "Office printer", finish.failureMessage
        )
        assertEquals(sentence, state["failureMessage"])
        assertNull(state["failureKey"])
    }
}
