package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JobProgressTest {
    private fun pct(progress: Int, status: String = "COMPLETED", lifecycle: String = "", estimate: Boolean = false, source: String = "PRINTER") =
        JobProgress.percent(progress, status, lifecycle, estimate, source)

    @Test fun reportedPercentAlwaysWins() {
        assertEquals(40, pct(40, status = "PRINTING"))
        assertEquals(0, pct(0, status = "COMPLETED"))
        assertEquals(100, pct(100, status = "COMPLETED", estimate = true))
    }

    @Test fun unreportedPercentOnAConfirmedCompletionIsOneHundred() {
        assertEquals(100, pct(-1))
        assertEquals(100, pct(-1, status = "x", lifecycle = "success"))
    }

    @Test fun unreportedPercentWithoutConfirmationStaysUnreported() {
        assertNull(pct(-1, estimate = true))
        assertNull(pct(-1, source = "APP"))
        assertNull(pct(-1, source = ""))
        assertNull(pct(-1, status = "PRINTING"))
        assertNull(pct(-1, status = "FAILED"))
    }

    @Test fun confirmationNeedsTerminalSuccessEstimateFalseAndPrinterSource() {
        assertTrue(JobProgress.completionConfirmed("SUCCESS", "", false, "printer"))
        assertFalse(JobProgress.completionConfirmed("SUCCESS", "", true, "PRINTER"))
        assertFalse(JobProgress.completionConfirmed("QUEUED", "PRINTING", false, "PRINTER"))
    }
}
