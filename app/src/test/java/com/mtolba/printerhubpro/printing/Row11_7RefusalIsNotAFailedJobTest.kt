package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.repo.UnidentifiedPrinterRefused
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

/**
 * Row 11.7: a refusal is not a failed job.
 *
 * The reprint path asks RetryGatePolicy.shouldRecordFailedJob before it writes a failure row
 * (PrinterRepository.kt:5469), and its doc comment has always said "a refusal that asks the user to
 * decide is not a failed job and must not create a history row". The code said less than the comment:
 * it excluded InterruptedSendException and nothing else, so every other refusal the app makes - the
 * submission guard's four and the Office route's one - was written to the history as a FAILED print
 * with an IPP error code read out of a sentence the app itself wrote.
 *
 * What this witnesses: the rule, at the one function that holds it. The wiring is not built here; it is
 * the pre-existing call at :5469, which is unchanged and is the only caller, so a test that asserted the
 * call site would be testing my own arrangement rather than the production path.
 *
 * Mutations that must turn this red: drop any one of the six type checks in shouldRecordFailedJob; or
 * replace the type checks with a message test, which is what the second-to-last case below forbids.
 */
class Row11_7RefusalIsNotAFailedJobTest {

    /** Every refusal the app throws before anything reached the printer. */
    private fun refusals() = listOf(
        "OfficeRefused" to OfficeRefused("TEXT_ROUTE_NOT_APPROVED_DOCX", "لا يمكن إرسال هذا الملف كصفحات نصية."),
        "JobSettingsRefused" to JobSettingsRefused("paperSize", "الحجم المختار غير مدعوم على هذه الطابعة."),
        "PrinterSendsFrozenRefused" to PrinterSendsFrozenRefused("p1", Reason("PRINTER_FROZEN", "الطابعة متوقفة عن الإرسال.")),
        "UnidentifiedPrinterRefused" to UnidentifiedPrinterRefused("k1"),
        "PrintDecisionChangedException" to PrintDecisionChangedException(
            Revalidation(valid = false, mustReaskUser = true, changes = emptyList())
        )
    )

    @Test
    fun everyRefusalTheAppMakesIsNotRecordedAsAFailedJob() {
        refusals().forEach { (name, refusal) ->
            assertFalse(
                "$name was recorded as a failed job, but nothing was sent to a printer",
                RetryGatePolicy.shouldRecordFailedJob(refusal)
            )
        }
    }

    @Test
    fun theUncertainSendRefusalIsStillNotRecorded() {
        assertFalse(
            "a send whose outcome is unknown is a decision for the person, not a failed job",
            RetryGatePolicy.shouldRecordFailedJob(
                InterruptedSendException("k1", RetryGatePolicy.DECISION_MESSAGE)
            )
        )
    }

    @Test
    fun aRealFailureIsStillRecorded() {
        listOf(
            IllegalStateException("boom") as Throwable,
            ConnectException("Connection refused"),
            IOException("socket closed")
        ).forEach {
            assertTrue(
                "${it.javaClass.simpleName} is a failure the history must keep",
                RetryGatePolicy.shouldRecordFailedJob(it)
            )
        }
    }

    @Test
    fun theTypeDecidesAndTheMessageDoesNot() {
        // A plain IllegalStateException carrying a refusal's own text is still a failure: the guard and the
        // Office route refuse with their own types, and matching on words would silently reclassify any
        // failure whose message happens to quote one.
        assertTrue(
            "a message that looks like a refusal made a real failure disappear from the history",
            RetryGatePolicy.shouldRecordFailedJob(IllegalStateException("PRINT_DECISION_CHANGED: changed"))
        )
        // And a refusal with no sentence at all is still a refusal, decided by its type.
        assertFalse(
            "a refusal was recorded because its message was empty",
            RetryGatePolicy.shouldRecordFailedJob(OfficeRefused("NO_TEXT_IN_DOCX", ""))
        )
    }
}
