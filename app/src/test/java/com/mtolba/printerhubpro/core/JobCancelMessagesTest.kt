package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Unit tests for JobCancelMessages: truthful Arabic cancel messages per outcome
 * (printer-confirmed IPP cancel, attempted-but-unconfirmed, no IPP handle, non-IPP).
 *
 * Every sentence here says what happened to THIS job: cancelled on the printer, cancelled here while the
 * printer never confirmed, or cancelled here with no printer-side cancel at all. None of them repeats the
 * host's English reason into an Arabic row, which the previous wording did for every non-IPP job.
 */
class JobCancelMessagesTest {

    @Test
    fun confirmedIppCancelIncludesPrinterJobId() {
        val message = JobCancelMessages.build(
            printerConfirmed = true,
            cancelAttempted = true,
            jobId = 42,
            protocolUsed = "IPP",
            transport = "NETWORK",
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
            transport = "NETWORK",
            reason = "Cancelled by user"
        )
        assertEquals(
            "أُلغيت المهمة محليًا فقط؛ لم تؤكد الطابعة الإلغاء (قد تستمر الطباعة).",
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
            transport = "NETWORK",
            reason = "Cancelled by user"
        )
        assertEquals(
            "أُلغيت المهمة محليًا فقط؛ لا يوجد مقبض IPP لإلغائها على الطابعة، وقد تستمر الطباعة.",
            message
        )
    }

    @Test
    fun ippProtocolMatchingIsCaseInsensitive() {
        val message = JobCancelMessages.build(
            printerConfirmed = false,
            cancelAttempted = false,
            jobId = -1,
            protocolUsed = "ipp",
            transport = "NETWORK",
            reason = "Cancelled by user"
        )
        assertEquals(
            "أُلغيت المهمة محليًا فقط؛ لا يوجد مقبض IPP لإلغائها على الطابعة، وقد تستمر الطباعة.",
            message
        )
    }

    @Test
    fun nonIppProtocolsSayTheJobWasCancelledHereAndNeverEchoTheHostReason() {
        for (protocol in listOf("RAW", "LPD", "AUTO", "USB")) {
            val message = JobCancelMessages.build(
                printerConfirmed = false,
                cancelAttempted = false,
                jobId = -1,
                protocolUsed = protocol,
                transport = "NETWORK",
                reason = "Cancelled by user"
            )
            assertEquals(protocol, "أُلغيت المهمة محليًا فقط.", message)
            assertFalse(
                "$protocol: the row is read in Arabic, so the host's English reason must not reach it",
                message.contains("Cancelled by user"),
            )
        }
    }

    @Test
    fun ippNameOnACableJobSaysCancelledHereWithNoIppWording() {
        val message = JobCancelMessages.build(
            printerConfirmed = false,
            cancelAttempted = false,
            jobId = -1,
            protocolUsed = "IPP",
            transport = "USB",
            reason = "Cancelled by user"
        )
        assertEquals(
            "a job carried over USB cannot have an IPP handle, so no IPP wording belongs here, " +
                "and the row still reads in Arabic",
            "أُلغيت المهمة محليًا فقط.",
            message
        )
    }

    @Test
    fun aBlankReasonStillGetsTheArabicSentence() {
        val message = JobCancelMessages.build(
            printerConfirmed = false,
            cancelAttempted = false,
            jobId = -1,
            protocolUsed = "RAW",
            transport = "NETWORK",
            reason = "  "
        )
        assertEquals("أُلغيت المهمة محليًا فقط.", message)
    }
}
