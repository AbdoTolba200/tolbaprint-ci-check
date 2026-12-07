package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.JobStatus
import org.junit.Assert.*
import org.junit.Test

/**
 * Spec 34.1 / 34.7: the printer's own status answer is what moves a checkpoint to PRINTING and, on direct
 * evidence only, to COMPLETED-CONFIRMED.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green): there is no Kotlin toolchain on the machine this was written on.
 * The applier's android job has to show this file compiling and these tests passing. Until that job is
 * green, the journal poll half is written, not proven.
 */
class PrinterJournalEvidenceTest {

    private fun accepted(): Pair<JobCheckpointJournal, String> {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        val key = "k"
        journal.begin(key, "p")
        journal.markSending(key)
        journal.markAccepted(key)
        return journal to key
    }

    @Test fun `the printer reporting processing moves an accepted job to printing`() {
        val (journal, key) = accepted()
        assertTrue(applyPrinterJournalEvidence(journal, key, JobStatus.PRINTING, false, "ipp:job-state=processing"))
        assertEquals(CheckpointStage.PRINTING, journal.get(key)?.stage)
    }

    @Test fun `a direct completed answer completes the job with its evidence`() {
        val (journal, key) = accepted()
        applyPrinterJournalEvidence(journal, key, JobStatus.PRINTING, false, "ipp:job-state=processing")
        assertTrue(applyPrinterJournalEvidence(journal, key, JobStatus.COMPLETED, true, "ipp:job-state=completed"))
        val entry = journal.get(key)
        assertEquals(CheckpointStage.COMPLETED, entry?.stage)
        assertTrue(entry!!.stage.terminal)
        assertEquals("ipp:job-state=completed", entry.detail)
    }

    @Test fun `an answer that is only an estimate does not complete the job`() {
        val (journal, key) = accepted()
        applyPrinterJournalEvidence(journal, key, JobStatus.PRINTING, false, "ipp:job-state=processing")
        assertFalse(applyPrinterJournalEvidence(journal, key, JobStatus.COMPLETED, false, "ipp:estimate"))
        assertEquals(CheckpointStage.PRINTING, journal.get(key)?.stage)
        assertFalse(journal.get(key)!!.stage.terminal)
    }
}
