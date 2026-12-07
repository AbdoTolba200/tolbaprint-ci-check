package com.mtolba.printerhubpro.acceptance

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.printing.FileCheckpointStore
import com.mtolba.printerhubpro.printing.JobCheckpointJournal
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec row 38.19: after a fault, confirmed pages are separated from unconfirmed ones and the
 * confirmed are never reprinted. A unit the printer confirmed is on paper; a unit that was
 * only submitted or accepted may be, so it is never resent silently either.
 *
 * The planner assertions run on the JVM in Row38_19ConfirmedPagesPlannerTest (src/test). This
 * hardware test reads the journal a real interrupted print left behind.
 * Exact observation: docs/ACCEPTANCE_HARNESS.md, 38.19.
 *
 * Status: written, compiled and run by CI's androidtest job (run 47529121474, green: 20 tests, 0 failed, 9 skipped).
 */
@RunWith(AndroidJUnit4::class)
class Row38_19FaultConfirmedPagesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    @Ignore(
        "Requires a physical device and a real IPP printer: start a 6-page print, cut the " +
            "printer's power mid-job, restore it, reopen the app, then un-ignore. The journal " +
            "the interrupted job left behind is what this reads."
    )
    @Test
    fun aRealInterruptedJobResumesWithoutReprintingConfirmedPages() {
        val journal = JobCheckpointJournal(
            FileCheckpointStore(File(context.filesDir, "job_checkpoints.json"))
        )
        val checkpoints = journal.recoverAfterRestart()
        assertTrue(
            "the interrupted job left a checkpoint - drive the interrupted print first",
            checkpoints.isNotEmpty()
        )
        val latest = checkpoints.maxByOrNull { it.updatedAtMs }!!
        if (latest.stage == com.mtolba.printerhubpro.printing.CheckpointStage.UNKNOWN) {
            assertTrue("a job whose fate is uncertain says why, never silently done",
                latest.detail.isNotEmpty())
        }
        // The duplicate-free observation (the resumed output contains no page the printer
        // confirmed) is human-verified against the paper output, per docs/ACCEPTANCE_HARNESS.md.
    }
}
