package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.brain.ui.BrainUiBridge
import com.mtolba.printerhubpro.brain.ui.BrainUiPort
import com.mtolba.printerhubpro.brain.ui.FaultView
import com.mtolba.printerhubpro.brain.ui.SavedListView
import com.mtolba.printerhubpro.brain.ui.SuggestionView
import com.mtolba.printerhubpro.faults.text.FaultDbAnswers
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.util.UUID

/**
 * A failed job now carries the printer's last reported state, so the fault panel can resolve the vendor
 * record from the printer's own words instead of from protocol text.
 *
 * These are real failures, not fixtures: each test sends a text job to a printer nothing answers on
 * (127.0.0.1:1), `printText` fails, and `registerFailure` writes the FAILED row. What is asserted is the
 * row the repository itself recorded, read back from the jobs flow, and - in the third test - the answer
 * the bridge gives for that row against the shipped vendor database
 * (`assets/faults/error_codes_v1.json`, 145 records).
 *
 * The third test is the one that matters: it fails if the extractor cannot resolve from the appended
 * line in the end-to-end shape, and it also fails if a job whose printer never reported anything starts
 * resolving, which is the "no invented fix" side of the same change.
 *
 * Robolectric and NATIVE SQLite mode follow PrinterRepositoryOpsTest; the file-backed test database
 * survives between methods, so every test owns its own printer id.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FailedJobPrinterStateTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var repo: PrinterRepository

    /** The brain, answering what it answers today; the vendor database rides beside it, unchanged. */
    private class FakeBrain : BrainUiPort {
        override suspend fun suggestSettings(
            printerId: String,
            fileFormat: String?,
            pageCount: Int?,
            kind: String?,
        ): SuggestionView? = null

        override suspend fun explainFault(printerId: String): FaultView? = null

        override suspend fun explainJobFailure(jobId: String): FaultView? =
            FaultView("PAPER_JAMMED", listOf("CLEAR_JAM"))

        override suspend fun listSaved(): SavedListView = SavedListView(emptyList(), 0L)
        override suspend fun deleteSaved(id: String): Boolean = false
        override suspend fun resetSaved(): Boolean = false
    }

    @Before
    fun setUp() = runBlocking {
        repo = PrinterRepository(context)
        BrainUiBridge.port = FakeBrain()
        BrainUiBridge.faultDb = null
        FaultDbAnswers.install(context, repo)
    }

    @After
    fun tearDown() {
        BrainUiBridge.port = null
        BrainUiBridge.faultDb = null
    }

    /**
     * A printer that cannot be reached: nothing listens on 127.0.0.1:1, so the RAW send fails at once
     * and the failure goes down the ordinary path into registerFailure.
     */
    private suspend fun failingPrinter(details: String, status: String): PrinterDevice {
        val printer = PrinterDevice(
            id = "p-faultstate-" + UUID.randomUUID().toString().take(8),
            name = "Fault state",
            ip = "127.0.0.1",
            rawSupported = true,
            rawPort = 1,
            connectionType = "LAN",
            status = status,
            brandHint = "Brother",
            modelHint = "MFC-L2710DW",
            lastStatusDetails = details,
        )
        repo.upsertPrinterRaw(printer)
        return printer
    }

    private fun payload() = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.UNKNOWN,
        quality = PrintQuality.UNKNOWN,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "عادي",
    )

    /** Sends a real job that really fails, and returns the FAILED row the repository recorded for it. */
    private suspend fun failOnce(printer: PrinterDevice): PrintJob {
        val result = repo.printText(printer, "fault state test", PrinterProtocol.RAW, payload())
        assertTrue("the send must fail: nothing answers on 127.0.0.1:1", result.isFailure)
        val job = repo.jobs.first().firstOrNull {
            it.printerId == printer.id && it.status == JobStatus.FAILED.name
        }
        assertNotNull("a FAILED job row must have been recorded", job)
        return job!!
    }

    // ---- 1. the line is there when the printer reported a state, and only then ----

    @Test
    fun `a failed job carries the printer's last reported state at failure`() = runBlocking {
        val printer = failingPrinter("Jam Tray", "ERROR")
        val job = failOnce(printer)
        val log = job.diagnosticLog

        assertTrue(
            "the labelled line must be on the failed job's log, got:\n" + log,
            log.contains("printer's last reported state at failure: "),
        )
        assertTrue("the printer's own words must survive on the row", log.contains("details=Jam Tray"))
        assertTrue("the state the row held is part of the line", log.contains("status=ERROR"))
        assertEquals(
            "the line is appended, so it is the last line and nothing was replaced",
            true,
            log.lines().last().startsWith("printer's last reported state at failure: "),
        )
        assertFalse("message is not touched by this change", job.message.contains("last reported state"))
        assertTrue("the failure text itself is still there", log.contains(job.message))
    }

    @Test
    fun `a failed job carries no line when the printer never reported a state`() = runBlocking {
        val printer = failingPrinter("", "UNKNOWN")
        val job = failOnce(printer)
        assertFalse(
            "nothing was reported, so no line may be written, got:\n" + job.diagnosticLog,
            job.diagnosticLog.contains("printer's last reported state"),
        )
    }

    // ---- 2. a real failure resolves the vendor record and its own steps ----

    @Test
    fun `a real failure's recorded log resolves the vendor record and its steps`() = runBlocking {
        assertNotNull(
            "the shipped database must be installed: assets/faults/error_codes_v1.json missing, or " +
                "unit tests do not see assets (android.testOptions.unitTests.includeAndroidResources = true)",
            BrainUiBridge.faultDb,
        )
        val printer = failingPrinter("Jam Tray", "ERROR")
        val job = failOnce(printer)

        val reply = BrainUiBridge.handle(
            BrainUiBridge.METHOD_EXPLAIN_JOB_FAILURE,
            mapOf("jobId" to job.id),
        )
        assertEquals(true, reply["ok"])
        assertEquals(
            "the record must be the one the printer's own words name",
            "brother|brother-mfc-l2710dw|display_message|Jam Tray",
            reply["dbRecordRef"],
        )
        assertEquals("Jam Tray", reply["dbKey"])
        assertEquals("The paper is jammed in the indicated paper tray.", reply["dbMeaningEn"])
        assertEquals(
            "Pull the paper tray out completely and remove all jammed paper.",
            reply["dbStepsEn"],
        )

        // The same path, on a job whose printer reported nothing: no record, no fix, no guess.
        val silentPrinter = failingPrinter("", "UNKNOWN")
        val silentJob = failOnce(silentPrinter)
        val silentReply = BrainUiBridge.handle(
            BrainUiBridge.METHOD_EXPLAIN_JOB_FAILURE,
            mapOf("jobId" to silentJob.id),
        )
        assertFalse(
            "a printer that reported nothing must resolve nothing",
            silentReply.containsKey("dbRecordRef"),
        )
    }
}
