package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * 34.5: «أنشئ Checkpoints دورية ومستمرة، واحفظها بطريقة دائمة تتحمل إغلاق التطبيق أو إعادة تشغيل الهاتف.»
 *
 * The witness is the restart, not the write. A job is checkpointed through the stages a real one goes
 * through - prepared, sending, accepted, printing - and through the per-unit progress a long job reports
 * while it prints. Accepted is not a formality to skip: [JobCheckpointJournal.markPrinting] moves only
 * from ACCEPTED, because "the printer is executing it" cannot follow from "the bytes left the device".
 * Then the process is simulated the way the app simulates it on the next launch: a NEW journal over the
 * SAME file, which is what PrinterRepository.jobJournal is built from on every start.
 *
 * Both halves of the sentence have to survive together. Durability alone is already witnessed by
 * JobCheckpointJournalTest and JobCheckpointCrossInstanceTest; what is not witnessed anywhere is that a
 * checkpoint carries its progress across the restart, and a checkpoint that keeps its stage but loses
 * how far it got would resume by reprinting pages the printer already has.
 */
@RunWith(RobolectricTestRunner::class) // real org.json, because the store is the thing under test
class Row34_5DurableCheckpointTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun file() = File(tmp.root, "job_checkpoints.json")

    @Test
    fun aJobCheckpointedWhilePrintingComesBackWithItsStageAndItsProgress() {
        val path = file()
        var now = 1_000L
        val first = JobCheckpointJournal(FileCheckpointStore(path), { now })
        first.begin("key-1", "printer-1")
        assertTrue(first.setPlan("key-1", copies = 2, pagesPerCopy = 3))
        first.markSending("key-1")
        assertTrue(first.markAccepted("key-1", printerJobId = "job-1", source = "ipp"))
        assertTrue(first.markPrinting("key-1", source = "ipp"))
        // What a long job reports as it goes: two of six units submitted, one of them confirmed.
        assertTrue(first.recordUnitSubmitted("key-1", 1, 1))
        assertTrue(first.recordUnitSubmitted("key-1", 1, 2))
        assertTrue(first.recordUnitConfirmed("key-1", 1, 1))
        now += 5_000

        // The control that makes the restart mean something: if the store wrote nothing, the assertion
        // below would pass against an empty file for the wrong reason.
        assertTrue("the checkpoint file must hold something before a restart proves anything", path.length() > 0L)

        val after = JobCheckpointJournal(FileCheckpointStore(path), { now })

        val restored = after.get("key-1")
        assertEquals("the job is still known after the restart", "key-1", restored?.idempotencyKey)
        assertEquals("the stage survived", CheckpointStage.PRINTING, restored?.stage)
        val progress = after.progressOf("key-1")
        assertEquals("the plan survived", 6, progress?.totalUnits)
        assertEquals("how far it had printed survived", 2, progress?.lastSubmittedUnit)
        assertEquals("what the printer had confirmed survived", 1, progress?.lastConfirmedUnit)
    }

    @Test
    fun aJobThatWasMidSendWhenTheProcessDiedIsRecoveredRatherThanLeftSending() {
        val path = file()
        var now = 2_000L
        val first = JobCheckpointJournal(FileCheckpointStore(path), { now })
        first.begin("key-2", "printer-2")
        assertTrue(first.setPlan("key-2", copies = 1, pagesPerCopy = 4))
        first.markSending("key-2")
        assertTrue(first.recordUnitSubmitted("key-2", 1, 1))

        val after = JobCheckpointJournal(FileCheckpointStore(path), { now })
        val recovered = after.recoverAfterRestart()

        assertEquals("the job that was mid-send is the one recovery answers with", 1, recovered.size)
        assertEquals("key-2", recovered.single().idempotencyKey)
        assertEquals(
            "a send whose outcome nobody saw is UNKNOWN, not SENDING: the next launch must not assume it failed",
            CheckpointStage.UNKNOWN,
            recovered.single().stage
        )
        assertEquals("and its progress came back with it", 1, recovered.single().progress.lastSubmittedUnit)
    }
}
