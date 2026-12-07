package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 43.2: the held-jobs filter and the four states. The filter is the part that fails silently - a
 * state literal that never matches gives an empty list on every printer, which reads as "nothing
 * waiting" and looks correct - and the states are what keep a failed question from becoming one.
 */
class HeldJobsViewTest {

    private fun answer(json: String) = RustNetBridge.parseHeldJobs(json)

    private val twoJobs = """
        {
          "ok": true, "operation": "Get-Jobs", "classification": "Success", "reason": "",
          "error": "", "endpointUrl": "ipps://10.0.0.5:631/ipp/print",
          "printerUri": "ipps://10.0.0.5:631/ipp/print", "ippStatusCode": 0,
          "ippStatusText": "successful-ok", "outcome": "success",
          "jobs": [
            {"jobId": 22, "jobName": "running.pdf", "jobState": "processing",
             "jobStateReasons": [], "jobHoldUntil": "", "user": "abdul", "sizeKOctets": 40},
            {"jobId": 21, "jobName": "held.pdf", "jobState": "pending-held",
             "jobStateReasons": ["job-hold-until-specified"], "jobHoldUntil": "indefinite",
             "user": "abdul", "sizeKOctets": 120}
          ]
        }
    """.trimIndent()

    @Test
    fun onlyAPendingHeldJobIsListedAsReleasable() {
        val view = HeldJobsView.from(answer(twoJobs), printerDeclaresHold = true)
        assertEquals(HeldJobsView.State.ROWS, view.state)
        assertEquals(1, view.rows.size)
        assertEquals(21, view.rows[0].jobId)
        assertEquals("held.pdf", view.rows[0].jobName)
        assertEquals("indefinite", view.rows[0].holdUntil)
    }

    @Test
    fun theHeldLiteralIsPendingHeldAndNotHeld() {
        // The mistake this pins: "held" is not an IPP job state, so a filter on it lists nothing on
        // any printer and the screen looks like a printer that holds nothing.
        assertEquals("pending-held", HeldJobsView.HELD_STATE)
        assertFalse(HeldJobsView.HELD_STATE == "held")
    }

    @Test
    fun aFailedQuestionIsNotAnEmptyPrinter() {
        val failed = answer(
            """
            {"ok": false, "operation": "Get-Jobs", "classification": "Unreachable",
             "reason": "connection refused", "error": "", "endpointUrl": "", "printerUri": "",
             "ippStatusCode": 0, "ippStatusText": "", "outcome": "failure", "jobs": []}
            """.trimIndent()
        )
        val view = HeldJobsView.from(failed, printerDeclaresHold = true)
        assertEquals(HeldJobsView.State.COULD_NOT_ASK, view.state)
        assertEquals("connection refused", view.reason)
        assertTrue(view.rows.isEmpty())
    }

    @Test
    fun anAnsweredPrinterHoldingNothingSaysSo() {
        val empty = answer(
            """
            {"ok": true, "operation": "Get-Jobs", "classification": "Success", "reason": "",
             "error": "", "endpointUrl": "ipps://p/ipp/print", "printerUri": "", "ippStatusCode": 0,
             "ippStatusText": "successful-ok", "outcome": "success", "jobs": []}
            """.trimIndent()
        )
        assertEquals(HeldJobsView.State.NONE, HeldJobsView.from(empty, true).state)
        // Same answer, no declaration: the printer answered, so its answer stands.
        assertEquals(HeldJobsView.State.NONE, HeldJobsView.from(empty, null).state)
    }

    @Test
    fun aPrinterThatNeverSaidItHoldsIsNotShownAsEmpty() {
        assertEquals(HeldJobsView.State.NOT_DECLARED, HeldJobsView.from(null, printerDeclaresHold = false).state)
        assertEquals(HeldJobsView.State.COULD_NOT_ASK, HeldJobsView.from(null, printerDeclaresHold = true).state)
        assertEquals(HeldJobsView.State.COULD_NOT_ASK, HeldJobsView.from(null, printerDeclaresHold = null).state)
    }
}
