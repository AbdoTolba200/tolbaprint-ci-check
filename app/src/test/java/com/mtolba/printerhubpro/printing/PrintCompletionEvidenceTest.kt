package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test

/** Spec 34.2/34.7: accepted is not completed, and completion needs printer evidence. */
class PrintCompletionEvidenceTest {
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore())

    private fun accepted(): Pair<JobCheckpointJournal, String> {
        val journal = journal()
        val key = "k"
        journal.begin(key, "p")
        journal.markSending(key)
        journal.markAccepted(key)
        return journal to key
    }

    @Test fun `an accepted job is not terminal and stays resumable`() {
        val (journal, key) = accepted()
        assertEquals(CheckpointStage.ACCEPTED, journal.get(key)?.stage)
        assertFalse(journal.get(key)!!.stage.terminal)
        assertTrue(journal.resumeCandidates().any { it.idempotencyKey == key })
    }

    @Test fun `blank evidence cannot complete a job`() {
        val (journal, key) = accepted()
        assertFalse(journal.markCompletedConfirmed(key, "  "))
        assertEquals(CheckpointStage.ACCEPTED, journal.get(key)?.stage)
    }

    @Test fun `printer evidence completes an accepted job`() {
        val (journal, key) = accepted()
        assertTrue(journal.markCompletedConfirmed(key, "ipp:job-state=completed"))
        assertEquals(CheckpointStage.COMPLETED, journal.get(key)?.stage)
        assertTrue(journal.get(key)!!.stage.terminal)
    }

    @Test fun `evidence cannot complete a job that was never accepted`() {
        val journal = journal()
        journal.begin("fresh", "p")
        assertFalse(journal.markCompletedConfirmed("fresh", "ipp:completed"))
        assertEquals(CheckpointStage.PREPARED, journal.get("fresh")?.stage)
    }
}
