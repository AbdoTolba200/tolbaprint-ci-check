package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.printing.CheckpointStage
import com.mtolba.printerhubpro.printing.FileCheckpointStore
import com.mtolba.printerhubpro.printing.JobCheckpointJournal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

/**
 * Row 34.2 / 34.1 / 34.7, the runtime half: a job reaches PRINTING and COMPLETED-CONFIRMED through the
 * repository's own poll, not by calling the journal function directly.
 *
 * [com.mtolba.printerhubpro.printing.PrinterJournalEvidenceTest] already proves what
 * applyPrinterJournalEvidence does when it is handed a printer answer. It cannot prove that anything
 * reaches it. These tests drive the real chain instead:
 *
 *   reconcileLiveJobs -> pollIppJobState -> recordJournalFromPrinter -> applyPrinterJournalEvidence
 *     -> markPrinting / markCompletedConfirmed
 *
 * The only thing replaced is the wire: PrinterRepository.ippGetJobAttributesCall is the same seam
 * ippCancelCall and ippHeldJobsCall already are, a pass-through in production. Everything else is the
 * production code, and the checkpoint is seeded and read through the production serialisation
 * (JobCheckpointJournal over FileCheckpointStore on the file the repository itself uses), so the test
 * cannot pass on a journal that only lives in the test's memory.
 *
 * Mutations that turn these red, and the reason each test exists:
 *  * drop the recordJournalFromPrinter call in pollIppJobState: the first two tests fail, the checkpoint
 *    stays ACCEPTED;
 *  * drop markPrinting from applyPrinterJournalEvidence: the first test fails;
 *  * drop markCompletedConfirmed, or write COMPLETED without printer evidence: the second test fails;
 *  * make the poll write PRINTING for any answer at all: the third test fails, because a queued answer
 *    must leave the checkpoint where it was.
 *
 * Written, not compiled, not run: there is no Kotlin or Android toolchain on the machine this was
 * written on. CI's Kotlin unit-test job is what compiles and runs it, and until that job is green this
 * file is written, not proven.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row34_2PrinterPollReachesJournalTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** The file the repository's own journal writes, so seeding and reading use the production store. */
    private val journalFile get() = File(context.filesDir, "job_checkpoints.json")

    private val submissionKey = "SUB-34-2-KEY"
    private val printerJobId = 7

    /**
     * Seeds the checkpoint the send path would have left: PREPARED, then SENDING, then ACCEPTED. Seeded
     * before the repository exists, because the repository's journal loads the file when it is built.
     */
    private fun seedAcceptedCheckpoint() {
        val journal = JobCheckpointJournal(FileCheckpointStore(journalFile))
        journal.begin(submissionKey, "printer-1")
        journal.markSending(submissionKey)
        journal.markAccepted(submissionKey)
        assertEquals("the seed did not reach ACCEPTED", CheckpointStage.ACCEPTED, stageOnDisk())
    }

    /** Read back through a fresh production journal, so the assertion reads the file the poll wrote. */
    private fun checkpointOnDisk() = JobCheckpointJournal(FileCheckpointStore(journalFile)).get(submissionKey)

    private fun stageOnDisk(): CheckpointStage? = checkpointOnDisk()?.stage

    private fun seedPrinterAndJob(trace: String): PrintJob {
        runBlocking {
            AppDatabase.get(context).printerDao().upsert(
                PrinterDevice(id = "printer-1", name = "P", ip = "192.0.2.10", ippSupported = true)
            )
        }
        val job = PrintJob(
            id = "job-34-2-$trace",
            printerId = "printer-1",
            printerName = "P",
            printerIp = "192.0.2.10",
            documentName = "d.pdf",
            protocolUsed = "IPP",
            status = JobStatus.SUBMITTED.name,
            lifecycleState = JobStatus.SUBMITTED.name,
            // One identity (gate run 48239775713): a journaled send's row carries the key the journal and
            // the tracking record are keyed by, exactly as registerSuccess builds it. The transport's own
            // submission id is passed to track() below and is deliberately a different string, so these
            // tests fail if the poll ever needs the transport id to find the record again.
            traceId = submissionKey,
            submissionKey = submissionKey
        )
        runBlocking { AppDatabase.get(context).printJobDao().upsert(job) }
        return job
    }

    /**
     * The tracking map and its writer are private, the same way CancelJobPrinterAnswerTest seeds them:
     * by reflection on rememberIppJobTracking, which the send path calls after Print-Job acceptance. The
     * last argument is the journal's key for this submission, and it is the whole point of the test.
     */
    private fun track(repo: PrinterRepository, trace: String) {
        val cfgClass = Class.forName("com.mtolba.printerhubpro.repo.PrinterRepository\$IppEndpointConfig")
        val cfg = cfgClass.declaredConstructors.single().apply { isAccessible = true }
            .newInstance("192.0.2.10", "192.0.2.10", 631, "/ipp/print", "ipp", "ipp")
        val m = PrinterRepository::class.java.declaredMethods.single {
            it.name == "rememberIppJobTracking" && it.parameterCount == 8 && !it.isSynthetic
        }.apply { isAccessible = true }
        m.invoke(repo, trace, printerJobId, cfg, "192.0.2.10", false, 1, 1, submissionKey)
    }

    /** A printer answer carrying [jobState], in the shape the native bridge returns. */
    private fun answer(jobState: Int) = RustNetBridge.IppOperationResult(
        ok = true, operation = "Get-Job-Attributes", traceRequestId = "t", classification = "ok", reason = "",
        scheme = "ipp", host = "192.0.2.10", port = 631, path = "/ipp/print",
        endpointUrl = "ipp://192.0.2.10:631/ipp/print", printerUri = "ipp://192.0.2.10:631/ipp/print",
        serviceType = "ipp", protocolHint = "ipp", httpStatus = 200, ippStatusCode = 0, ippStatusText = "",
        requestId = 1, tcpReachable = true, httpPostCount = 1,
        requestHasCopies = false, requestHasMediaSource = false, requestHasSides = false,
        requestHasPrintColorMode = false, requestHasPrintQuality = false, requestHasPrintScaling = false,
        requestHasPageRanges = false, requestedCopies = 1, copiesSupportedReported = false,
        copiesSupportedValues = "", attributes = emptyList(), jobId = printerJobId, jobState = jobState,
        outcome = "ok", error = ""
    )

    @Test
    fun `the printers processing answer moves the checkpoint to printing through the repository poll`() {
        seedAcceptedCheckpoint()
        val repo = PrinterRepository(context)
        seedPrinterAndJob("TRACE-34-2-A")
        track(repo, "FLUTTER-34-2-A")
        repo.ippGetJobAttributesCall = { _, _, _, _ -> answer(5) }

        runBlocking { repo.reconcileLiveJobs(now = System.currentTimeMillis()) }

        assertEquals(
            "the poll did not reach markPrinting for an accepted job the printer reports processing",
            CheckpointStage.PRINTING,
            stageOnDisk()
        )
    }

    @Test
    fun `the printers completed answer moves the checkpoint to completed with the printers own evidence`() {
        seedAcceptedCheckpoint()
        val repo = PrinterRepository(context)
        seedPrinterAndJob("TRACE-34-2-B")
        track(repo, "FLUTTER-34-2-B")
        val firstPoll = System.currentTimeMillis()
        repo.ippGetJobAttributesCall = { _, _, _, _ -> answer(5) }
        runBlocking { repo.reconcileLiveJobs(now = firstPoll) }
        assertEquals(CheckpointStage.PRINTING, stageOnDisk())

        // The poll interval is 8s after a successful poll, so the second pass runs a minute later.
        repo.ippGetJobAttributesCall = { _, _, _, _ -> answer(9) }
        runBlocking { repo.reconcileLiveJobs(now = firstPoll + 60_000) }

        assertEquals(
            "the poll did not reach markCompletedConfirmed for a job the printer reported completed",
            CheckpointStage.COMPLETED,
            stageOnDisk()
        )
        val checkpoint = checkpointOnDisk()
        assertNotNull(checkpoint)
        assertTrue("a completed checkpoint must be terminal", checkpoint!!.stage.terminal)
        // The evidence names the printer's own job handle, so this checkpoint can only come from this poll.
        assertTrue(
            "the checkpoint carries no printer evidence: ${checkpoint.detail}",
            checkpoint.detail.contains("jobId=$printerJobId")
        )
    }

    @Test
    fun `a queued answer leaves the checkpoint where it was`() {
        // The sensitivity check: the two tests above must not be passing on any answer at all.
        seedAcceptedCheckpoint()
        val repo = PrinterRepository(context)
        seedPrinterAndJob("TRACE-34-2-C")
        track(repo, "FLUTTER-34-2-C")
        repo.ippGetJobAttributesCall = { _, _, _, _ -> answer(3) }

        runBlocking { repo.reconcileLiveJobs(now = System.currentTimeMillis()) }

        assertEquals(
            "a queued job is not printing, so the checkpoint must stay ACCEPTED",
            CheckpointStage.ACCEPTED,
            stageOnDisk()
        )
    }
}
