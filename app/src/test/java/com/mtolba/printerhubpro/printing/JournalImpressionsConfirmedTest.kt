package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.JobStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 34.3: the printer's own impression count moves the confirmed watermark before the job finishes.
 *
 * The rule this file holds in place: the watermark only ever follows a number the printer reported, and
 * it never runs past the plan. A count that is absent, zero, or impossible confirms nothing at all.
 */
class JournalImpressionsConfirmedTest {

    private fun planned(copies: Int, pagesPerCopy: Int): Pair<JobCheckpointJournal, String> {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        val key = "k"
        journal.begin(key, "p")
        journal.markSending(key)
        journal.markAccepted(key)
        journal.setPlan(key, copies, pagesPerCopy)
        return journal to key
    }

    @Test
    fun `the printers impression count confirms the pages it says came out`() {
        val (journal, key) = planned(copies = 2, pagesPerCopy = 3)

        val recorded = recordImpressionsConfirmed(journal, key, 4)

        // Four units of three pages over two copies: the whole first copy, then one page of the second.
        assertEquals(4, recorded)
        val progress = journal.progressOf(key)!!
        assertEquals(4, progress.lastConfirmedUnit)
        assertEquals(4, progress.lastSubmittedUnit)
        assertEquals(4, progress.lastAcceptedUnit)
        // Confirming pages is not completing the job: only a terminal answer does that.
        assertFalse(journal.get(key)!!.stage.terminal)
    }

    @Test
    fun `a count larger than the plan confirms the whole plan and no more`() {
        val (journal, key) = planned(copies = 2, pagesPerCopy = 3)

        recordImpressionsConfirmed(journal, key, 99)

        assertEquals(6, journal.progressOf(key)!!.lastConfirmedUnit)
    }

    @Test
    fun `a count of zero, or none at all, confirms nothing`() {
        val (journal, key) = planned(copies = 2, pagesPerCopy = 3)

        assertEquals(0, recordImpressionsConfirmed(journal, key, 0))
        assertEquals(0, recordImpressionsConfirmed(journal, key, -3))
        assertEquals(0, journal.progressOf(key)!!.lastConfirmedUnit)

        // The attribute not being reported at all is not a zero: the poll still records the state it
        // did get, and the confirmed watermark stays where it was.
        applyPrinterJournalEvidence(journal, key, JobStatus.PRINTING, false, "ipp:job-state=processing")
        assertEquals(0, journal.progressOf(key)!!.lastConfirmedUnit)
    }

    @Test
    fun `a job with no plan records nothing`() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        val key = "k"
        journal.begin(key, "p")
        journal.markSending(key)
        journal.markAccepted(key)

        assertEquals(0, recordImpressionsConfirmed(journal, key, 5))
        assertEquals(0, journal.progressOf(key)!!.lastConfirmedUnit)
    }

    @Test
    fun `a terminal answer still confirms the whole plan after a partial count`() {
        val (journal, key) = planned(copies = 2, pagesPerCopy = 3)
        recordImpressionsConfirmed(journal, key, 2)

        assertTrue(applyPrinterJournalEvidence(journal, key, JobStatus.COMPLETED, true, "ipp:job-state=completed"))

        assertEquals(6, journal.progressOf(key)!!.lastConfirmedUnit)
        assertEquals(CheckpointStage.COMPLETED, journal.get(key)!!.stage)
    }

    @Test
    fun `a partial count travels through the evidence applier`() {
        val (journal, key) = planned(copies = 1, pagesPerCopy = 5)

        assertTrue(
            applyPrinterJournalEvidence(
                journal = journal,
                submissionKey = key,
                state = JobStatus.PRINTING,
                confirmedComplete = false,
                evidence = "ipp:job-state=processing",
                impressionsCompleted = 3
            )
        )
        assertEquals(3, journal.progressOf(key)!!.lastConfirmedUnit)
    }
}
