package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PrintSubmitResultsTest {

    @Test
    fun `error code is stable for the UI`() {
        assertEquals("INTERRUPTED_SEND_DECISION_REQUIRED", PrintSubmitResults.ERROR_INTERRUPTED_SEND_DECISION_REQUIRED)
    }

    @Test
    fun `interrupted result carries the submission key and no claim about printed pages`() {
        val result = PrintSubmitResults.interruptedSendDecisionRequired("k|printer-1", "maybe printed")
        assertEquals(false, result["submitted"])
        assertEquals("INTERRUPTED_SEND_DECISION_REQUIRED", result["error"])
        assertEquals("k|printer-1", result["submissionKey"])
        assertEquals("maybe printed", result["message"])
        assertEquals(false, result["pagesPrintedKnown"])
        assertNull(result["interruptedAtPage"])
        assertFalse(result.containsKey("requestId"))
    }

    @Test
    fun `null message becomes an empty string so the channel never sends a null body`() {
        val result = PrintSubmitResults.interruptedSendDecisionRequired("k|printer-1", null)
        assertEquals("", result["message"])
    }
}
