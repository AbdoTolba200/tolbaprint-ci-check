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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

/**
 * Row 11.4: a send the app refuses itself is not recorded as a failed print carrying an IPP code the
 * printer never reported.
 *
 * Row 11.5 proves the record for the text path (printText, its paper preflight) and Row 11.6 reads the
 * other two branches rather than running them. The path this test runs is the one a document actually
 * takes: printFiles, whose preflight refusal is caught by the same `is PrintRefused ->` branch and whose
 * `else ->` beneath it is the only writer of a FAILED row in the repository (registerFailure, which reads
 * an IPP error code out of the failure text). If the refusal ever fell into that else, the row would be
 * written with an errorCode read from a sentence this app wrote, and the printer was never asked.
 *
 * What this witnesses: a real printFiles call on a printer that reports no paper comes back as a
 * PrintRefused with the paper code, and leaves no history row at all - so no row carries an errorCode, no
 * tracking record is marked FAILED, and nothing sits in the queue.
 *
 * Mutations that must turn this red: drop the `is PrintRefused ->` case from the files branch so the
 * refusal falls into `else ->`; or make paperPreflightMessage return null for an empty printer, which
 * sends the call past the preflight into the send itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row11_4RefusalIsNotAFailedPrintTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** A printer that answers on RAW and reports no paper: the preflight refuses before anything is sent. */
    private fun printer() = PrinterDevice(
        id = "p-11-4",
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

    @Test
    // Block body, not an expression body: `= runBlocking { ... }` returns whatever the block's last
    // expression is, and JUnit rejects a @Test method that is not void - which is exactly how this one
    // failed on its first real build ("should be void"). The body is the fix, not a cast.
    fun `a paper refusal at printFiles writes no failed print and carries no IPP code`() {
      runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        val printer = printer()
        val traceId = "FILES-1700000011600-1104a001"

        // The preflight refuses before the file is read, so the bytes only need to be a file.
        val document = File(context.cacheDir, "row-11-4-document.pdf").apply {
            writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D, 0x31, 0x2E, 0x37))
        }

        val outcome = repo.printFiles(
            printer = printer,
            resolver = context.contentResolver,
            uris = listOf(android.net.Uri.fromFile(document)),
            protocol = PrinterProtocol.RAW,
            payload = payload(traceId)
        )

        val error = outcome.exceptionOrNull()
        assertNotNull("the refused submit came back as nothing at all", error)
        assertTrue(
            "expected the paper refusal, got ${error?.javaClass?.simpleName}: ${error?.message}",
            error is PrintRefused
        )
        assertEquals(
            "the refusal lost its code",
            PrintRefused.PAPER_PREFLIGHT,
            (error as PrintRefused).code
        )

        // The row's own claim, in two parts: there is no failed print, and nothing carries an IPP code.
        val rows = AppDatabase.get(context).printJobDao().getAllOnce()
        assertEquals("a submit refused before anything was sent was written to the history", 0, rows.size)
        assertTrue(
            "a refused submit left a job row carrying an IPP error code: ${rows.map { it.errorCode }}",
            rows.none { it.errorCode != null }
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

        document.delete()
      }
    }
}
