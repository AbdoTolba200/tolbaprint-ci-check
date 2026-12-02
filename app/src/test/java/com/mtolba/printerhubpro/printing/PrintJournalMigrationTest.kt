package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Spec 34.1: the journal's persistence and its single door to completion.
 *
 * Two properties that the state tests cannot see: an entry written by an older build must survive the
 * state fold instead of vanishing, and there must be no path to COMPLETED that does not carry printer
 * evidence. A job that silently disappears from the journal on the first launch after an update is
 * data loss on exactly the path recovery exists for.
 */
class PrintJournalMigrationTest {

    private fun tempFile(): File =
        File(Files.createTempDirectory("journal-migration").toFile(), "checkpoints.json")

    @Test fun `an entry written as INTERRUPTED_UNCERTAIN loads as unknown and is not skipped`() {
        val file = tempFile()
        file.writeText(
            """[{"key":"k1","printerId":"p","stage":"INTERRUPTED_UNCERTAIN","attempt":1,""" +
                """"updatedAtMs":1000,"detail":"Canceled while sending"}]"""
        )
        val journal = JobCheckpointJournal(FileCheckpointStore(file))
        val loaded = journal.get("k1")
        assertNotNull("a legacy uncertain entry must not be dropped on load", loaded)
        assertEquals(CheckpointStage.UNKNOWN, loaded?.stage)
        assertTrue(loaded!!.stage.uncertain)
        assertFalse(loaded.stage.terminal)
        assertTrue(loaded.detail.contains("Canceled while sending"))
    }

    @Test fun `a legacy uncertain entry still asks the user rather than resuming`() {
        val file = tempFile()
        file.writeText(
            """[{"key":"k2","printerId":"p","stage":"INTERRUPTED_UNCERTAIN","attempt":1,""" +
                """"updatedAtMs":1000,"detail":"app died during SENDING"}]"""
        )
        val journal = JobCheckpointJournal(FileCheckpointStore(file))
        assertTrue(journal.begin("k2", "p") is BeginDecision.NeedsUserConfirmation)
        assertFalse(journal.resumable().any { it.idempotencyKey == "k2" })
    }

    @Test fun `completion is reachable only through evidence`() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        journal.begin("k", "p")
        journal.markSending("k")
        journal.markAccepted("k")
        journal.markPrinting("k")

        // No blank-evidence path completes the job from any of the non-terminal stages.
        assertFalse(journal.markCompletedConfirmed("k", ""))
        assertFalse(journal.markCompletedConfirmed("k", "   "))
        assertEquals(CheckpointStage.PRINTING, journal.get("k")?.stage)

        // And the only method that reaches COMPLETED requires evidence.
        assertTrue(journal.markCompletedConfirmed("k", "ipp:job-state=completed"))
        assertEquals(CheckpointStage.COMPLETED, journal.get("k")?.stage)
    }

    @Test fun `an unknown job is resumed only by an explicit user decision`() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        journal.begin("k", "p")
        journal.markSending("k")
        journal.markAccepted("k")
        journal.markUnknown("k", "printer purged the job")

        // Nothing automatic moves it: not begin, not a second begin, not resumable().
        assertTrue(journal.begin("k", "p") is BeginDecision.NeedsUserConfirmation)
        assertTrue(journal.begin("k", "p") is BeginDecision.NeedsUserConfirmation)
        assertFalse(journal.resumable().any { it.idempotencyKey == "k" })
        assertEquals(CheckpointStage.UNKNOWN, journal.get("k")?.stage)

        // The explicit decision does, and only then.
        assertTrue(journal.confirmResend("k"))
        assertEquals(CheckpointStage.PREPARED, journal.get("k")?.stage)
    }
}
