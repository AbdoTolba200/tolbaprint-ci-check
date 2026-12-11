package com.mtolba.printerhubpro.printing

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.harness.SubmitOutcome
import com.mtolba.printerhubpro.harness.SubmitRoad
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.repo.PrinterRepository
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

/**
 * Row 11.9: a document the app cannot read is the app's own work failing, and it is neither a refusal nor a
 * send failure. Before this, the read failure was a plain `error(...)`, so the submit path's catch-all wrote
 * a FAILED history row and registerFailure read an IPP error code out of the app's own sentence.
 *
 * What this witnesses: a prepared file with neither a temp file nor a source uri refuses with
 * DocumentUnreadable, the message is the bare key the screen words, and no history row, no FAILED tracking
 * state and no learning sample are written.
 *
 * Mutations that must turn this red: put `error("Cannot read prepared file")` back at the read site, or drop
 * the `is DocumentUnreadable ->` case from the submit path's catch. The first makes the error an
 * IllegalStateException again and fails the type assertion; the second lets it reach registerFailure and
 * fails the history, tracking and learning assertions.
 *
 * Known gap, named rather than hidden: the second read site, printFiles' own `?: throw DocumentUnreadable()`,
 * has no test of its own. Reaching it needs a content resolver that returns null for a real uri, and the
 * Robolectric shadow throws FileNotFoundException instead, which is a different failure and stays one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row11_9UnreadableDocumentIsNotAPrinterFailureTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Answers on RAW, reports nothing wrong with its paper, so no preflight refuses before the read. */
    private fun printer() = PrinterDevice(
        id = "p-11-9",
        name = "Reader",
        ip = "127.0.0.1",
        rawSupported = true,
        rawPort = 1,
        connectionType = "LAN",
        status = "IDLE"
    )

    private fun payload(traceId: String) = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.UNKNOWN,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "عادي",
        requestTraceId = traceId
    )

    private fun usageFile() = File(context.filesDir, "print-usage-outcomes.tsv")

    @Test
    fun `an unreadable document is typed, says its own key and writes no failed job`() = runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        usageFile().delete()
        val printer = printer()
        val traceId = "TEXT-1700000011900-1109a001"

        val outcome = SubmitRoad.drive {
            repo.printPreparedFiles(
                printer = printer,
                files = listOf(
                    PrintDocumentHelper.PreparedPrintFile(
                        displayName = "gone.pdf",
                        mimeType = "application/pdf",
                        sizeBytes = 0L,
                        sourceUri = null,
                        tempFile = null
                    )
                ),
                protocol = PrinterProtocol.RAW,
                payload = payload(traceId),
                // The plan is confirmed because this test is about what happens when the file cannot be
                // read, not about the confirmation gate. Without it the gate refuses first with
                // PRINT_DECISION_CHANGED and the document is never opened, so the test would assert the
                // gate's sentence instead of the unreadable-document one.
                planConfirmed = true
            )
        }

        val error = (outcome as? SubmitOutcome.Refused)?.error
        assertTrue(
            "expected the unreadable-document type, got $outcome",
            error is DocumentUnreadable
        )
        assertEquals(
            "the refusal lost its key, so the screen has nothing to word",
            DocumentUnreadable.KEY,
            error?.message
        )
        assertEquals(
            "a document the app could not read was written to the history as a printer failure",
            0,
            AppDatabase.get(context).printJobDao().getAllOnce().size
        )
        assertNotEquals(
            "registerFailure ran - the tracking record for this request says FAILED",
            JobStatus.FAILED,
            JobTrackingEngine.snapshot(traceId)?.state
        )
        assertFalse(
            "an unreadable document was written to the learning store as a failed job",
            usageFile().exists()
        )
    }
}
