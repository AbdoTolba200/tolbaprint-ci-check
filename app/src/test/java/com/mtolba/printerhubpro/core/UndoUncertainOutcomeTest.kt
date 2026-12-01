package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.flutter.PrintSubmitResults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 62e: a send whose outcome is unknown is not a dispatch failure. These pin the code that reaches the
 * UI on both paths (held and immediate), and that neither path claims a page count.
 */
class UndoUncertainOutcomeTest {

    private val uncertain = FlutterUiBridgeContract.ErrorCodes.OUTCOME_UNCERTAIN

    @Test
    fun `an uncertain hold ends FAILED with its own code, not DISPATCH_FAILED`() {
        val finish = finishOf(UndoDispatchResult.failed(uncertain))
        assertEquals("FAILED", finish.state)
        assertEquals("OUTCOME_UNCERTAIN", finish.failureCode)
        assertEquals("", finish.failureKey)
        assertNotEquals(FlutterUiBridgeContract.ErrorCodes.DISPATCH_FAILED, finish.failureCode)
    }

    @Test
    fun `the hold state map carries the uncertain code and offers no undo`() {
        val map = UndoHoldStateView.of("FAILED", uncertain, "", 0L, "report.pdf", "Office printer")
        assertEquals("FAILED", map["state"])
        assertEquals("OUTCOME_UNCERTAIN", map["failureCode"])
        assertEquals(false, map["undoPossible"])
        assertNull(map["failureKey"])
    }

    @Test
    fun `the immediate path returns its own error and nothing submitted`() {
        val result = PrintSubmitResults.outcomeUncertain("no final answer")
        assertEquals(false, result["submitted"])
        assertEquals("OUTCOME_UNCERTAIN", result["error"])
        assertEquals("no final answer", result["message"])
        assertEquals(false, result["pagesPrintedKnown"])
    }

    @Test
    fun `a missing message never becomes a claim about the job`() {
        val result = PrintSubmitResults.outcomeUncertain(null)
        assertEquals("", result["message"])
        assertNull(result["interruptedAtPage"])
        assertEquals(false, result["pagesPrintedKnown"])
    }
}
