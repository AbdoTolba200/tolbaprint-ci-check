package com.mtolba.printerhubpro.printing

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Row 50.91: the extracted text may not take the file's place unless someone was asked and answered.
 *
 * The row's sentence is about the send path, not about the sentence a screen shows: a submit that carries no
 * answer used to reach the text route and print it anyway, because an absent answer fell back to the plan's
 * confirmation. These tests drive the repository entry point production calls, so the refusal is proved where
 * the job is decided rather than in a helper beside it.
 *
 * The mutation that must make the first test fail: putting the fallback back
 * ([OfficePrintPlan.textAnswerFrom] returning the plan's confirmation for an absent argument). The second test
 * is the control - the same submit carrying the answer gets past the gate and fails later, at the transport,
 * because there is no printer on this machine.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row50_91UnansweredTextRouteTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** RAW and unsaved: the printer reported no formats, so the Office decision cannot take the native route. */
    private fun printer() = PrinterDevice(
        id = "p-50-91",
        name = "No Ask",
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
                ("<w:document><w:body><w:p><w:r><w:t>Hello letter</w:t></w:r></w:p></w:body></w:document>")
                    .toByteArray()
            )
            z.closeEntry()
        }
        return out.toByteArray()
    }

    private fun planFile(printer: PrinterDevice, displayName: String, requestId: String): CanonicalPrintPlan {
        val temp = File.createTempFile("row50_91", ".docx").apply { writeBytes(docx()) }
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

    @Test
    fun `a submit that carried no answer is refused, and nothing is sent`() = runBlocking {
        val printer = printer()
        val plan = planFile(printer, "q3.docx", "UI_PRINT-1700000009100-50b09101")
        val outcome = PrinterRepository(context).submitCanonicalPrintPlan(
            printer,
            plan,
            pageRangeFor = { "All" }
        )

        val error = outcome.exceptionOrNull()
        assertTrue(
            "expected the office refusal, got ${error?.javaClass?.simpleName}: ${error?.message}",
            error is OfficeRefused
        )
        assertEquals("TEXT_ROUTE_NOT_APPROVED", (error as OfficeRefused).code)
        assertEquals(OfficePrintPlan.TEXT_NOT_APPROVED_MESSAGE, error.message)
    }

    @Test
    fun `the same submit carrying the answer gets past the gate`() = runBlocking {
        val printer = printer()
        val plan = planFile(printer, "q3-answered.docx", "UI_PRINT-1700000009101-50b09102")
        val outcome = PrinterRepository(context).submitCanonicalPrintPlan(
            printer,
            plan,
            officeTextApproved = true,
            pageRangeFor = { "All" }
        )

        val error = outcome.exceptionOrNull()
        assertFalse(
            "the answer did not get past the gate: ${error?.message}",
            error is OfficeRefused && error.code == "TEXT_ROUTE_NOT_APPROVED"
        )
    }
}
