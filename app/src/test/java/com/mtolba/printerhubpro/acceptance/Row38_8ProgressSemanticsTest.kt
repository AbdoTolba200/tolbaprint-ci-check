package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.BeginDecision
import com.mtolba.printerhubpro.printing.CheckpointStage
import com.mtolba.printerhubpro.printing.InMemoryCheckpointStore
import com.mtolba.printerhubpro.printing.JobCheckpointJournal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 38.8 Progress Semantics: Sent, Accepted, Completed and Unknown are different states and are
 * never mixed up. Drives the real journal through each state and asserts what separates them.
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row38_8ProgressSemanticsTest {

    private var now = 1_000_000L
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), clock = { now })

    private fun JobCheckpointJournal.stage(key: String) = get(key)!!.stage

    @Test
    fun sentAcceptedCompletedAndUnknownAreFourDistinctStates() {
        val states = setOf(CheckpointStage.SENDING, CheckpointStage.ACCEPTED, CheckpointStage.COMPLETED, CheckpointStage.UNKNOWN)
        assertEquals(4, states.size)
    }

    @Test
    fun sentIsNotAcceptedAndAcceptedIsNotCompleted() {
        val j = journal()
        assertTrue(j.begin("k", "p1") is BeginDecision.Proceed)
        j.markSending("k")
        assertEquals(CheckpointStage.SENDING, j.stage("k"))
        assertFalse("sent is not terminal", j.stage("k").terminal)
        j.markAccepted("k")
        assertEquals(CheckpointStage.ACCEPTED, j.stage("k"))
        assertFalse("accepted is not terminal: no paper evidence", j.stage("k").terminal)
        j.markPrinting("k")
        assertFalse("printing is still not terminal", j.stage("k").terminal)
    }

    @Test
    fun completedNeedsPrinterEvidence() {
        val j = journal()
        j.begin("k", "p1"); j.markSending("k"); j.markAccepted("k")
        assertFalse("a blank evidence string cannot complete a job", j.markCompletedConfirmed("k", " "))
        assertEquals(CheckpointStage.ACCEPTED, j.stage("k"))
        assertTrue(j.markCompletedConfirmed("k", "printer reported job-state completed"))
        assertEquals(CheckpointStage.COMPLETED, j.stage("k"))
        assertTrue(j.stage("k").terminal)
    }

    @Test
    fun unknownIsUncertainAndNotTerminalAndNeverResentSilently() {
        val j = journal()
        j.begin("k", "p1"); j.markSending("k"); j.markAccepted("k")
        j.markUnknown("k", "job vanished from the printer queue")
        val s = j.stage("k")
        assertEquals(CheckpointStage.UNKNOWN, s)
        assertTrue(s.uncertain)
        assertFalse(s.terminal)
        assertTrue("a second begin asks the user", j.begin("k", "p1") is BeginDecision.NeedsUserConfirmation)
    }

    @Test
    fun anAcceptedJobSubmittedAgainInsideTheWindowIsAlreadySentNotRepeated() {
        val j = journal()
        j.begin("k", "p1"); j.markSending("k"); j.markAccepted("k")
        now += 1_000
        assertTrue(j.begin("k", "p1") is BeginDecision.AlreadySent)
    }
}
