package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for JobCancelMessages: truthful Arabic cancel messages per outcome
 * (printer-confirmed IPP cancel, attempted-but-unconfirmed, no IPP handle, non-IPP).
 */
class JobCancelMessagesTest {

    @Test
    fun confirmedIppCancelIncludesPrinterJobId() {
        val message = JobCancelMessages.build(
            printerConfirmed = true,
            cancelAttempted = true,
            jobId = 42,
            protocolUsed = "IPP",
            reason = "Cancelled by user"
        )
        assertEquals("أُلغيت المهمة على الطابعة عبر IPP (job-id=42).", message)
    }

    @Test
    fun attemptedButUnconfirmedIppCancelWarnsPrintingMayContinue() {
        val message = JobCancelMessages.build(
            printerConfirmed = false,
            cancelAttempted = true,
            jobId = 42,
            protocolUsed = "IPP",
            reason = "Cancelled by user"
        )
        assertEquals(
            "أُلغي الإلغاء محليًا فقط؛ لم يؤكد الطابعة الإلغاء (قد تستمر الطباعة).",
            message
        )
    }

    @Test
    fun ippJobWithoutHandleStatesNoIppHandle() {
        val message = JobCancelMessages.build(
            printerConfirmed = false,
            cancelAttempted = false,
            jobId = -1,
            protocolUsed = "IPP",
            reason = "Cancelled by user"
        )
        assertEquals("أُلغي الإلغاء محليًا فقط (لا مقبض IPP لمتابعة الطباعة).", message)
    }

    @Test
    fun ippProtocolMatchingIsCaseInsensitive() {
        val message = JobCancelMessages.build(
            printerConfirmed = false,
            cancelAttempted = false,
            jobId = -1,
            protocolUsed = "ipp",
            reason = "Cancelled by user"
        )
        assertEquals("أُلغي الإلغاء محليًا فقط (لا مقبض IPP لمتابعة الطباعة).", message)
    }

    @Test
    fun nonIppProtocolsKeepThePlainReason() {
        for (protocol in listOf("RAW", "LPD", "AUTO", "USB")) {
            val message = JobCancelMessages.build(
                printerConfirmed = false,
                cancelAttempted = false,
                jobId = -1,
                protocolUsed = protocol,
                reason = "Cancelled by user"
            )
            assertEquals(protocol, "Cancelled by user", message)
        }
    }

    @Test
    fun nonIppWithBlankReasonFallsBackToLocalOnlyMessage() {
        val message = JobCancelMessages.build(
            printerConfirmed = false,
            cancelAttempted = false,
            jobId = -1,
            protocolUsed = "RAW",
            reason = "  "
        )
        assertEquals("أُلغي الإلغاء محليًا فقط.", message)
    }
}
