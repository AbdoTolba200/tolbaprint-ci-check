package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test

/** Spec 34.1's state table: only confirmed completion and failure are terminal. */
class PrintJournalSpecStatesTest {
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore())

    private fun accepted(key: String = "k"): Pair<JobCheckpointJournal, String> {
        val journal = journal()
        journal.begin(key, "p")
        journal.markSending(key)
        journal.markAccepted(key)
        return journal to key
    }

    @Test fun `accepted printing and unknown are all non terminal`() {
        assertFalse(CheckpointStage.ACCEPTED.terminal)
        assertFalse(CheckpointStage.PRINTING.terminal)
        assertFalse(CheckpointStage.UNKNOWN.terminal)
        assertFalse(CheckpointStage.SENDING.terminal)
        assertTrue(CheckpointStage.COMPLETED.terminal)
        assertTrue(CheckpointStage.FAILED.terminal)
    }

    @Test fun `a printing job still needs evidence to complete`() {
        val (journal, key) = accepted()
        assertTrue(journal.markPrinting(key))
        assertEquals(CheckpointStage.PRINTING, journal.get(key)?.stage)
        assertFalse(journal.get(key)!!.stage.terminal)
        assertTrue(journal.markCompletedConfirmed(key, "ipp:job-state=completed"))
        assertEquals(CheckpointStage.COMPLETED, journal.get(key)?.stage)
    }

    @Test fun `a purged job becomes unknown not completed`() {
        val (journal, key) = accepted()
        assertTrue(journal.markUnknown(key, "printer purged the job; no status answer"))
        assertEquals(CheckpointStage.UNKNOWN, journal.get(key)?.stage)
        assertFalse(journal.get(key)!!.stage.terminal)
        assertTrue(journal.get(key)!!.stage.uncertain)
    }

    @Test fun `an unknown job is never silently resent`() {
        val (journal, key) = accepted()
        journal.markUnknown(key, "unreadable status")
        val decision = journal.begin(key, "p")
        assertTrue(decision is BeginDecision.NeedsUserConfirmation)
    }

    @Test fun `an unknown job is surfaced as needing the user rather than resumable`() {
        val (journal, key) = accepted()
        journal.markUnknown(key, "unreadable status")
        assertTrue(journal.pendingUserDecisions().any { it.idempotencyKey == key })
        assertFalse(journal.resumable().any { it.idempotencyKey == key })
    }

    @Test fun `a job that was never accepted cannot be marked printing or unknown`() {
        val journal = journal()
        journal.begin("fresh", "p")
        assertFalse(journal.markPrinting("fresh"))
        assertFalse(journal.markUnknown("fresh", "nothing sent"))
        assertEquals(CheckpointStage.PREPARED, journal.get("fresh")?.stage)
    }
}
