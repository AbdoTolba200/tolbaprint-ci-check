package com.mtolba.printerhubpro.acceptance

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.JobEventEntity
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.printing.FileCheckpointStore
import com.mtolba.printerhubpro.printing.JobCheckpointJournal
import com.mtolba.printerhubpro.printing.TraceIdRules
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec row 38.16: one unified job identity and one state log across Flutter, Kotlin and Rust.
 *
 * The emulator test proves the Kotlin half: one trace id, passing the shared id rules, ties
 * the live tracking engine to the Room job row and to the persisted job_events state log.
 * The hardware test proves the whole clause: after a real print driven from the Flutter UI,
 * the same identity is on the Room row, the state log, and the checkpoint journal the
 * Rust-facing submit path writes. Exact observation: docs/ACCEPTANCE_HARNESS.md, 38.16.
 *
 * Status: written, compiled and run by CI's androidtest job (run 47529121474, green: 20 tests, 0 failed, 9 skipped).
 */
@RunWith(AndroidJUnit4::class)
class Row38_16UnifiedJobIdentityTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val traceId = "acc3816" + System.currentTimeMillis().toString(36)

    @After
    fun cleanup() {
        JobTrackingEngine.clearSnapshot(traceId)
    }

    @Test
    fun oneTraceIdTiesTrackingEngineToRoomJobRowAndStateLog() = runBlocking {
        assertNotNull("the acceptance id must pass the shared id rules", TraceIdRules.accept(traceId))
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val job = PrintJob(
                printerName = "Acceptance Printer",
                printerIp = "192.0.2.10",
                documentName = "fixture.pdf",
                protocolUsed = "IPP 631",
                traceId = traceId
            )
            val event = JobTrackingEngine.markSubmitted(traceId)
            val applied = JobTrackingEngine.apply(job, event)
            assertEquals(traceId, applied.traceId)
            assertEquals(JobStatus.SUBMITTED.name, applied.lifecycleState)

            db.printJobDao().upsert(applied)
            val byTrace = db.printJobDao().findByTraceId(traceId)
            assertNotNull("the Room job row must be findable by the same id", byTrace)
            assertEquals(job.id, byTrace!!.id)

            db.historyDao().insertJobEvent(
                JobEventEntity(
                    jobId = job.id,
                    traceId = traceId,
                    state = event.state.name,
                    statusSource = event.statusSource,
                    truthfulEstimate = event.truthfulEstimate,
                    progressPercent = event.progressPercent,
                    message = event.message
                )
            )
            val events = db.historyDao().getJobEventsByJob(job.id, 10)
            assertTrue("state log rows exist for the job", events.isNotEmpty())
            assertTrue(
                "every state-log row carries the same identity",
                events.all { it.traceId == traceId && it.jobId == job.id }
            )
        } finally {
            db.close()
        }
    }

    @Ignore(
        "Requires a physical Android device plus a real IPP printer on the same network: " +
            "print a 2-page PDF from the app's Flutter UI first, then un-ignore. An emulator " +
            "has no real printer and this test can never pass there."
    )
    @Test
    fun flutterKotlinAndRustShareOneIdAfterARealPrint() = runBlocking {
        val db = AppDatabase.get(context)
        val last = db.printJobDao().getLastJob()
            ?: error("no print recorded - drive a real print from the Flutter UI first")
        assertTrue("the job row carries the shared identity", TraceIdRules.isValid(last.traceId))

        val events = db.historyDao().getJobEventsByJob(last.id, 100)
        assertTrue("a state log exists for the printed job", events.isNotEmpty())
        assertTrue(
            "the state log is keyed by the same identity",
            events.all { it.traceId == last.traceId }
        )

        val journal = JobCheckpointJournal(
            FileCheckpointStore(File(context.filesDir, "job_checkpoints.json"))
        )
        val checkpoints = journal.recoverAfterRestart()
        assertTrue(
            "the submit-path journal references the same identity as the Room job row",
            checkpoints.any { it.idempotencyKey.contains(last.traceId) || it.detail.contains(last.traceId) }
        )
        Unit
    }
}
