package com.mtolba.printerhubpro.printing

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.data.AppDatabase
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
import com.mtolba.printerhubpro.repo.PrintJobQueueHolder
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

/**
 * Rows 11.5 and 11.6: a refusal is a type, not a catch, and it is not a failed job.
 *
 * The refusals these rows are about were thrown as bare IllegalStateException or IllegalArgumentException,
 * so nothing downstream could tell them from a real failure: printText's catch-all wrote a FAILED row for a
 * job that was never sent, and registerFailure then read an IPP error code out of the app's own sentence.
 * A catch for one of them at one of the three entry points would have left the other two recording
 * failures, which is why the fix is the type: PrintRefused is thrown at every site where the app refuses a
 * job itself, and OfficeRefused is its subclass.
 *
 * What these tests witness:
 *  1. printText's paper preflight arrives as a PrintRefused with its own code and sentence, and leaves no
 *     history row, no FAILED tracking state, no queue entry and no learning sample;
 *  2. the transport limits (11.6) refuse with the same type and their own codes;
 *  3. an OfficeRefused is a PrintRefused and keeps its code, so the Office path cannot drift back to a
 *     sibling type that the three catches would miss;
 *  4. the retry gate records none of them as a failed job.
 *
 * Mutations that must turn this red: change any throw site back to `error(...)` or IllegalArgumentException;
 * drop the `is PrintRefused ->` case from printText's when; remove `error !is PrintRefused` from
 * RetryGatePolicy.shouldRecordFailedJob; make OfficeRefused a sibling again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row11_5RefusalIsATypeNotAFailureTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** A printer that answers on RAW and reports no paper: the preflight refuses before anything is sent. */
    private fun printer() = PrinterDevice(
        id = "p-11-5",
        name = "Out of Paper",
        ip = "127.0.0.1",
        rawSupported = true,
        rawPort = 1,
        connectionType = "LAN",
        status = "IDLE",
        paperStatus = "EMPTY"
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

    /** 35.1: the file the decision weights are learned from. Deleted before each test, never written after. */
    private fun usageFile() = File(context.filesDir, "print-usage-outcomes.tsv")

    @Test
    fun `a paper refusal at printText is typed and writes no failed job`() = runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        usageFile().delete()
        val printer = printer()
        val traceId = "TEXT-1700000011500-1105a001"

        val outcome = repo.printText(printer, "hello", PrinterProtocol.RAW, payload(traceId))

        val error = outcome.exceptionOrNull()
        assertTrue(
            "expected the paper refusal, got ${error?.javaClass?.simpleName}: ${error?.message}",
            error is PrintRefused
        )
        assertEquals("the refusal lost its code", PrintRefused.PAPER_PREFLIGHT, (error as PrintRefused).code)
        assertTrue(
            "the refusal lost the sentence the person reads: ${error.message}",
            error.message.orEmpty().contains("paper issue")
        )
        assertEquals(
            "a submit refused before anything was sent was written to the history",
            0,
            AppDatabase.get(context).printJobDao().getAllOnce().size
        )
        assertNotEquals(
            "registerFailure ran - the tracking record for this request says FAILED",
            JobStatus.FAILED,
            JobTrackingEngine.snapshot(traceId)?.state
        )
        assertTrue(
            "the refused submit is still sitting in the queue as a finished job",
            PrintJobQueueHolder.queue.snapshot(printer.id).isEmpty()
        )
        assertFalse(
            "a refused submit was written to the learning store as a failed job",
            usageFile().exists()
        )
    }

    @Test
    fun `the transport limits refuse with the same type`() {
        val tooLarge = assertThrows(PrintRefused::class.java) {
            TransportPayloadLimits.validateOutgoingPayload(
                bytes = ByteArray(65 * 1024 * 1024),
                isBluetooth = false,
                isUsb = false
            )
        }
        assertEquals(PrintRefused.PAYLOAD_TOO_LARGE, tooLarge.code)
        assertTrue(tooLarge.message.orEmpty().contains("Split the document"))

        val empty = assertThrows(PrintRefused::class.java) {
            TransportPayloadLimits.validateOutgoingPayload(bytes = ByteArray(0), isBluetooth = false, isUsb = false)
        }
        assertEquals(PrintRefused.PAYLOAD_EMPTY, empty.code)
    }

    @Test
    fun `an office refusal is a print refusal and keeps its own code`() {
        val refused: PrintRefused = OfficeRefused("TEXT_ROUTE_NOT_APPROVED_DOCX", "sentence")
        assertEquals("TEXT_ROUTE_NOT_APPROVED", refused.code)
        assertTrue("an OfficeRefused stopped being an IllegalStateException", refused is IllegalStateException)
        assertEquals("the Office plan's own reason was lost", "TEXT_ROUTE_NOT_APPROVED_DOCX", (refused as OfficeRefused).reason)
    }

    @Test
    fun `no refusal is recorded as a failed job by the retry gate`() {
        val refusals = listOf(
            PrintRefused(PrintRefused.NO_PROTOCOL_KNOWN, "x"),
            PrintRefused(PrintRefused.PAPER_PREFLIGHT, "x"),
            PrintRefused(PrintRefused.SECURE_PRINT, "x"),
            PrintRefused(PrintRefused.PAYLOAD_EMPTY, "x"),
            PrintRefused(PrintRefused.PAYLOAD_TOO_LARGE, "x"),
            PrintRefused(PrintRefused.ROTATION, "x"),
            OfficeRefused("NO_TEXT_IN_DOCX", "x")
        )
        refusals.forEach {
            assertFalse(
                "${it.code} was recorded as a failed job, but nothing was sent to a printer",
                RetryGatePolicy.shouldRecordFailedJob(it)
            )
        }
        assertTrue(
            "a real failure stopped being recorded",
            RetryGatePolicy.shouldRecordFailedJob(IllegalStateException("boom"))
        )
    }
}
