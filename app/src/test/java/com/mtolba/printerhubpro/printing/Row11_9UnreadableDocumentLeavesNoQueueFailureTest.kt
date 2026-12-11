package com.mtolba.printerhubpro.printing

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.harness.SubmitOutcome
import com.mtolba.printerhubpro.harness.SubmitRoad
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.repo.PrintJobQueueHolder
import com.mtolba.printerhubpro.repo.PrinterRepository
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 11.9, the queue half: an unreadable document must leave nothing on the queue that says a printer
 * failed. The history row and the learning sample are covered by
 * [Row11_9UnreadableDocumentIsNotAPrinterFailureTest]; this one is the third surface, the one a person
 * actually reads.
 *
 * The queue entry exists before the lane runs - the submit path enqueues it at the waiting point, so a
 * queued job reads as queued rather than not existing - and the lane closes it FAILED on the way out,
 * whatever the outcome was. For a refusal the entry is then purged; for an unreadable document it was
 * left behind, so the queue screen said "failed" about a job that was never sent.
 *
 * What this witnesses: after the refusal the entry is gone. Nothing here asserts that the queue is empty
 * in general, only that this submission left no FAILED row behind it.
 *
 * Mutations that must turn this red: put the PrintRefused-only test back on the purge line, and the
 * entry stays closed as FAILED and is reported here by id and state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row11_9UnreadableDocumentLeavesNoQueueFailureTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Answers on RAW, reports nothing wrong with its paper, so no preflight refuses before the read. */
    private fun printer() = PrinterDevice(
        id = "p-11-9-queue",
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

    @Test
    fun `an unreadable document leaves no entry marked failed on the queue`() = runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        // Finished entries from any earlier test in this class are not this submission's business.
        PrintJobQueueHolder.queue.purgeFinished()
        val before = PrintJobQueueHolder.queue.snapshot().map { it.id }.toSet()

        val outcome = SubmitRoad.drive {
            repo.printPreparedFiles(
                printer = printer(),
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
                payload = payload("TEXT-1700000011900-1109a002"),
                // The plan is confirmed so the confirmation gate does not refuse first; this test is about
                // what the queue is left holding after the read fails, not about the gate.
                planConfirmed = true
            )
        }

        // Reaching this type is what proves the lane ran and therefore that the entry was enqueued:
        // the submit path enqueues before the lane and the read happens inside it.
        assertTrue(
            "expected the unreadable-document refusal, got $outcome",
            (outcome as? SubmitOutcome.Refused)?.error is DocumentUnreadable
        )

        val added = PrintJobQueueHolder.queue.snapshot().filter { it.id !in before }
        assertTrue(
            "an unreadable document left the queue holding ${added.map { "${it.id}=${it.state}" }}, " +
                "so the queue screen says a printer failed a job that was never sent",
            added.none { it.state == QueuedJobState.FAILED }
        )
    }
}
