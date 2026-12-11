package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 38.16: the submission key is the job's identity, and the printer-side job id is an attribute
 * recorded on it when the printer answers - never before. These witnesses hold the join between the
 * two: at most one printer-side id per submission key, and none invented while the printer has not
 * issued one.
 *
 * Searched for before writing: no test in app/src/test asserts either half. Row34_4 records an id
 * and reloads it; nothing asserts the absence of one before acceptance, or that a second acceptance
 * cannot add a second id.
 */
class Row38_16OnePrinterIdPerSubmissionKeyTest {

    private fun journal(): JobCheckpointJournal =
        JobCheckpointJournal(InMemoryCheckpointStore(), clock = { 1_000L })

    @Test
    fun noPrinterIdExistsBeforeThePrinterAnswers() {
        val journal = journal()
        assertTrue(journal.begin("key-1", "printer-a") is BeginDecision.Proceed)
        journal.markSending("key-1")

        val sending = journal.get("key-1")!!
        assertEquals("the printer has issued nothing yet", "", sending.printerJobId)
        assertTrue("no acceptance reply exists yet", sending.acceptanceReplies.isEmpty())
    }

    @Test
    fun anAnswerWithoutAnIdRecordsNoIdRatherThanAnInventedOne() {
        val journal = journal()
        journal.begin("key-2", "printer-a")
        journal.markSending("key-2")
        journal.markAccepted("key-2", printerJobId = "", source = "RAW_9100_NO_ANSWER")

        val accepted = journal.get("key-2")!!
        assertEquals("", accepted.printerJobId)
        assertEquals(1, accepted.acceptanceReplies.size)
        assertEquals("", accepted.acceptanceReplies.single().printerJobId)
    }

    @Test
    fun aSubmissionKeyCarriesOnePrinterIdEvenWhenAcceptanceArrivesTwice() {
        val journal = journal()
        journal.begin("key-3", "printer-a")
        journal.markSending("key-3")
        assertTrue(journal.markAccepted("key-3", printerJobId = "printer-job-9", source = "IPP_PRINT_JOB_ACCEPTED"))

        // A second acceptance for the same key must not add a second id: the key is already ACCEPTED,
        // and markAccepted only moves a job that is SENDING.
        assertFalse(journal.markAccepted("key-3", printerJobId = "printer-job-10", source = "IPP_PRINT_JOB_ACCEPTED"))

        val accepted = journal.get("key-3")!!
        assertEquals("printer-job-9", accepted.printerJobId)
        assertEquals(1, accepted.acceptanceReplies.size)
        assertEquals("printer-job-9", accepted.acceptanceReplies.single().printerJobId)
    }

    @Test
    fun twoSubmissionKeysKeepTheirOwnIds() {
        val journal = journal()
        journal.begin("key-4", "printer-a")
        journal.markSending("key-4")
        journal.markAccepted("key-4", printerJobId = "printer-job-11")
        journal.begin("key-5", "printer-a")
        journal.markSending("key-5")

        assertEquals("printer-job-11", journal.get("key-4")!!.printerJobId)
        assertEquals("the second job has no id until the printer answers", "", journal.get("key-5")!!.printerJobId)
    }
}
