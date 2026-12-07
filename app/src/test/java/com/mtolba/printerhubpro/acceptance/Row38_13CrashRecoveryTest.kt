package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.BeginDecision
import com.mtolba.printerhubpro.printing.CheckpointStage
import com.mtolba.printerhubpro.printing.FileCheckpointStore
import com.mtolba.printerhubpro.printing.JobCheckpointJournal
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Row 38.13 Crash Recovery, JVM half: kill the process while a job is sending, start a new one
 * from the same file, and check the history is restored without inventing a state. Closing the app
 * or rebooting the phone mid-job on a device is the hardware half and is not run here.
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row38_13CrashRecoveryTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun journal(file: File) = JobCheckpointJournal(FileCheckpointStore(file))

    @Test
    fun aKilledSendBecomesUnknownAndKeepsItsPageProgress() {
        val file = File(tmp.root, "checkpoints.json")
        val before = journal(file)
        before.begin("job1", "p1")
        before.markSending("job1")
        assertTrue(before.setPlan("job1", 2, 3))
        before.recordUnitSubmitted("job1", 1, 1)
        before.recordUnitAccepted("job1", 1, 1)
        before.recordUnitConfirmed("job1", 1, 1)
        // process dies here: nothing else is written

        val after = journal(file)
        val changed = after.recoverAfterRestart()
        assertEquals(listOf("job1"), changed.map { it.idempotencyKey })
        val cp = after.get("job1")
        assertNotNull(cp)
        assertEquals("never invented as completed or failed", CheckpointStage.UNKNOWN, cp!!.stage)
        assertTrue(cp.detail.contains("may or may not"))
        val progress = after.progressOf("job1")
        assertNotNull(progress)
        assertEquals(1, progress!!.lastConfirmedUnit)
        assertEquals(6, progress.totalUnits)
    }

    @Test
    fun afterTheRestartTheSameJobIsNotResentWithoutTheUser() {
        val file = File(tmp.root, "checkpoints.json")
        val before = journal(file)
        before.begin("job2", "p1"); before.markSending("job2")
        val after = journal(file)
        after.recoverAfterRestart()
        assertTrue(after.begin("job2", "p1") is BeginDecision.NeedsUserConfirmation)
    }

    @Test
    fun aJobThatNeverStartedSendingIsLeftAlone() {
        val file = File(tmp.root, "checkpoints.json")
        journal(file).begin("job3", "p1")
        val after = journal(file)
        assertTrue(after.recoverAfterRestart().isEmpty())
        assertEquals(CheckpointStage.PREPARED, after.get("job3")!!.stage)
    }
}
