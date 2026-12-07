package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A failed job's reason has to reach the screen as the failure, not as a second copy of the
 * transport's own message.
 *
 * The defect this closes: jobFullSummary sent job.message as "explanation" for every row, and
 * live_job_screen's _humanReadableError returns a non-empty explanation before it ever consults its
 * table (live_job_screen.dart:147). So for a failed row - the only rows the table exists for - the
 * table never ran, and the user read the raw string: on the IPP path
 * "IPP Print-Job failed: <reason> [class=..., http=..., ipp=..., outcome=..., code=...]", on the RAW
 * path whatever Java said. The field that fed the translator was the field that bypassed it.
 *
 * A failed row now carries no explanation, so the screen's table sees failureReason and falls back to
 * the raw text only when it recognises nothing. Nothing is lost: failureReason still carries the
 * message verbatim.
 *
 * Mutations that must turn this red: put job.message back into "explanation" for a failed row; drop
 * failureReason for a failed row; stop sending the status line as explanation for a row that did not
 * fail.
 */
class JobFailureReasonIsNotADiagnosticDumpTest {

    private val dump =
        "IPP Print-Job failed: rejected [class=client-error, http=400, ipp=1023:bad-request, outcome=failed, code=3]"

    private fun job(message: String, status: String) = PrintJob(
        printerName = "Office HP",
        printerIp = "10.0.0.5",
        documentName = "Report.pdf",
        protocolUsed = "IPP",
        status = status,
        lifecycleState = status,
        message = message,
        fileType = "pdf",
        pageCount = 1
    )

    @Test
    fun aFailedJobDoesNotHandItsTransportMessageOverAsTheExplanation() {
        val row = FlutterUiBridgeMapper.jobFullSummary(job(dump, "FAILED"))

        assertEquals("the screen's own table must be reachable for a failed row", "", row["explanation"])
        assertEquals("and the raw message is still on the row, unchanged", dump, row["failureReason"])
    }

    @Test
    fun aJobThatDidNotFailKeepsItsStatusLine() {
        val row = FlutterUiBridgeMapper.jobFullSummary(job("Submitted through RAW", "COMPLETED"))

        assertEquals("Submitted through RAW", row["explanation"])
        assertEquals("", row["failureReason"])
    }
}
