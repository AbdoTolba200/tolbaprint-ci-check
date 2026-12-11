package com.mtolba.printerhubpro.printing

import android.net.Uri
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
import com.mtolba.printerhubpro.repo.PrintJobQueueHolder
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Row 50.89: a submit the app itself refused is a refusal, not a printer failure.
 *
 * sendFileByProtocol throws [OfficeRefused] for an Office file whose route is REFUSED, and that throw lands
 * inside the submission's own try. The catch-all beside it treated every exception as a failed send, so
 * registerFailure wrote a FAILED row and read an IPP error code out of text that was never the printer's
 * answer. With the native engine absent - which is the case in this JVM process - that read throws
 * DiscoveryChannelUnavailable, so the person was told the discovery channel was down when what happened is
 * that they never answered the office question. With the engine present it is quieter and worse: a job the
 * printer never received is recorded as a printer error.
 *
 * What these tests pin, in the order the row asks for it:
 *  1. the refusal arrives as [OfficeRefused], with its code and its own sentence intact;
 *  2. no job row is written, so the history gains nothing for a submit that never left the device;
 *  3. the tracking record for the request is not FAILED, which is the first thing registerFailure does;
 *  4. no IPP error code was read. In this JVM process that read throws, so an [OfficeRefused] arriving at all
 *     is the witness that the path was not entered, and the assertion names the outcome it excludes. On a
 *     device the read does not throw - it records a code - so there this assertion proves nothing and the
 *     witnesses are the two absences below it: no row, and no learning sample.
 *
 * The mutation that must make these fail: deleting the `is OfficeRefused ->` case from either catch, which
 * puts the refusal back on the registerFailure path - the red this row was found by.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row50_89OfficeRefusalNotAFailureTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** RAW and unsaved: the printer reported no formats, so the Office decision cannot take the native route. */
    private fun printer() = PrinterDevice(
        id = "p-50-89",
        name = "No Answer",
        ip = "127.0.0.1",
        rawSupported = true,
        rawPort = 1,
        connectionType = "LAN",
        status = "IDLE"
    )

    private fun payload() = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.UNKNOWN,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "عادي"
    )

    /** A real docx: a zip whose word/document.xml holds one paragraph, so the text route has text to print. */
    private fun docx(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write(
                ("<w:document><w:body><w:p><w:r><w:t>Refused letter</w:t></w:r></w:p></w:body></w:document>")
                    .toByteArray()
            )
            z.closeEntry()
        }
        return out.toByteArray()
    }

    private fun docxFile(): File = File.createTempFile("row50_89", ".docx").apply { writeBytes(docx()) }

    private fun planFile(printer: PrinterDevice, displayName: String, requestId: String): CanonicalPrintPlan {
        val temp = docxFile()
        return buildCanonicalPrintPlan(
            printer = printer,
            selectedProtocol = PrinterProtocol.RAW,
            requestedPayload = payload(),
            executionPath = PrintExecutionPath.DIRECT_BACKEND,
            sourceUris = emptyList(),
            selectedPages = emptySet(),
            totalPages = 1,
            pageRangeText = "All",
            preparedDocuments = listOf(
                CanonicalPreparedDocument(
                    displayName = displayName,
                    mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    sizeBytes = temp.length(),
                    tempFile = temp,
                    pageCount = 1
                )
            ),
            requestId = requestId
        ).copy(confirmed = true)
    }

    /**
     * The three assertions the row asks for, in one place: the refusal arrives intact, the history gained no
     * row, and the request was never marked FAILED.
     */
    private suspend fun assertRefusalNotFailure(
        outcome: SubmitOutcome<Unit>,
        printerId: String,
        traceId: String,
        label: String
    ) {
        val error = (outcome as? SubmitOutcome.Refused)?.error
        assertTrue(
            "$label: expected the office refusal, got ${error?.javaClass?.simpleName}: ${error?.message}",
            error is OfficeRefused
        )
        assertEquals("$label: the refusal lost its code", "TEXT_ROUTE_NOT_APPROVED", (error as OfficeRefused).code)
        assertEquals(
            "$label: the refusal lost its own sentence",
            OfficePrintPlan.TEXT_NOT_APPROVED_MESSAGE,
            error.message
        )
        assertEquals(
            "$label: a submit refused before anything was sent was written to the history",
            0,
            AppDatabase.get(context).printJobDao().getAllOnce().size
        )
        assertNotEquals(
            "$label: registerFailure ran - the tracking record for this request says FAILED",
            JobStatus.FAILED,
            JobTrackingEngine.snapshot(traceId)?.state
        )
        assertTrue(
            "$label: the refused submit is still sitting in the queue as a finished job",
            PrintJobQueueHolder.queue.snapshot(printerId).isEmpty()
        )
        assertTrue(
            "$label: a refused submit was written to the learning store as a failed job",
            !usageFile().exists()
        )
    }

    /** 35.1: the file the decision weights are learned from. Deleted before each test, never written after. */
    private fun usageFile() = File(context.filesDir, "print-usage-outcomes.tsv")

    @Test
    fun `a refused prepared-file submit is a refusal, not a failed job`() = runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        usageFile().delete()
        val printer = printer()
        val plan = planFile(printer, "refused.docx", "UI_PRINT-1700000008900-50a08901")

        val outcome = SubmitRoad.drive {
            repo.submitCanonicalPrintPlan(printer, plan, pageRangeFor = { "All" })
        }

        assertRefusalNotFailure(outcome, printer.id, plan.requestId, "prepared files")
    }

    @Test
    fun `a refused file submit takes the same road through printFiles`() = runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        usageFile().delete()
        val printer = printer()
        val temp = docxFile()

        val outcome = SubmitRoad.drive {
            repo.printFiles(
                printer,
                context.contentResolver,
                listOf(Uri.fromFile(temp)),
                PrinterProtocol.RAW,
                payload().copy(requestTraceId = "FILES-1700000008901-50a08902")
            )
        }

        assertRefusalNotFailure(outcome, printer.id, "FILES-1700000008901-50a08902", "printFiles")
    }
}
