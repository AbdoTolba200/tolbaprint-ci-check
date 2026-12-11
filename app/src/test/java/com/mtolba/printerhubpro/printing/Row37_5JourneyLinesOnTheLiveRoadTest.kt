package com.mtolba.printerhubpro.printing

import androidx.test.platform.app.InstrumentationRegistry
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
import com.mtolba.printerhubpro.repo.PrinterRepository
import com.mtolba.printerhubpro.util.PrintDocumentHelper.PreparedPrintFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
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
 * 37.5: one correlation id for the journey, and a structured line for each transition.
 *
 * The witness drives the roads production calls - printPreparedFiles and submitCanonicalPrintPlan - and
 * then reads what was actually written, through PrintJourney.recent(), rather than calling the logger
 * and asking it about itself. The id the caller started with has to be the id on the line: that is what
 * makes the journey one journey, and a line written under an id of the repository's own choosing fails
 * the first assertion. A refusal has to leave a line too, under the flow's own id, because a journey
 * that stops is the case where the person most needs to see where it stopped.
 *
 * What this does NOT prove. It does not re-prove redaction: JourneyLogTest owns that, and the lines this
 * road writes carry a printer name and counts, not a credential, so there is nothing here for the
 * redactor to remove. It does not prove a line for every transition the row lists - the UI and channel
 * steps are written by the Flutter side - and it does not reach a printer: the road dies at the native
 * engine in a JVM, which is what SubmitRoad.drive is for.
 *
 * Mutation: make printPreparedFiles use nextSubmissionId() instead of the payload's requestTraceId for
 * the journey line, and the first test reds (the line is there, under an id nobody asked for). Make
 * logRefusal skip the journey line, and the second reds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row37_5JourneyLinesOnTheLiveRoadTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun startFromAnEmptyJourney() = PrintJourney.clear()

    @After
    fun leaveNoJourneyBehind() = PrintJourney.clear()

    private fun printer() = PrinterDevice(
        id = "p-37-5",
        name = "Journey",
        ip = "127.0.0.1",
        rawSupported = true,
        rawPort = 1,
        connectionType = "LAN",
        status = "IDLE"
    )

    private fun payload(traceId: String = "") = PrintPayload(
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

    private fun pdfFile(): PreparedPrintFile {
        val temp = File.createTempFile("row37_5", ".pdf")
        temp.writeBytes("%PDF-1.4\n%%EOF\n".toByteArray())
        return PreparedPrintFile(
            displayName = "row37_5.pdf",
            mimeType = "application/pdf",
            sizeBytes = temp.length(),
            tempFile = temp
        )
    }

    /** A real docx whose text route the office gate refuses when the submit carries no answer. */
    private fun docx(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write("<w:document><w:body><w:p><w:r><w:t>Hello letter</w:t></w:r></w:p></w:body></w:document>".toByteArray())
            z.closeEntry()
        }
        return out.toByteArray()
    }

    private fun textPlan(requestId: String): CanonicalPrintPlan {
        val temp = File.createTempFile("row37_5", ".docx").apply { writeBytes(docx()) }
        return buildCanonicalPrintPlan(
            printer = printer(),
            selectedProtocol = PrinterProtocol.RAW,
            requestedPayload = payload(),
            executionPath = PrintExecutionPath.DIRECT_BACKEND,
            sourceUris = emptyList(),
            selectedPages = emptySet(),
            totalPages = 1,
            pageRangeText = "All",
            preparedDocuments = listOf(
                CanonicalPreparedDocument(
                    displayName = "row37_5.docx",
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
    fun `the repository writes its transition under the id the caller started with`() = runBlocking {
        val requestId = "UI_PRINT-1700003705000-37050001"
        val outcome = SubmitRoad.drive {
            PrinterRepository(context).printPreparedFiles(
                printer = printer(),
                files = listOf(pdfFile()),
                protocol = PrinterProtocol.RAW,
                payload = payload(requestId)
            )
        }
        assertTrue(
            "expected the road to pass the gate and die at the missing native engine, was $outcome",
            outcome is SubmitOutcome.NativeEngineMissing
        )

        val written = PrintJourney.recent()
        val underThisId = written.filter { it.startsWith("journey=$requestId ") }
        assertTrue("nothing was written under the submission's own id; the journey held $written", underThisId.isNotEmpty())
        assertTrue(
            "the repository's own transition is missing: $underThisId",
            underThisId.any { it.contains("step=${JourneyLog.Step.REPOSITORY.name}") }
        )
        val underAnotherId = written.filterNot { it.startsWith("journey=$requestId ") }
        assertTrue(
            "the journey was split: lines were written under another id: $underAnotherId",
            underAnotherId.isEmpty()
        )
    }

    @Test
    fun `a refusal leaves a line under the flow's own id`() = runBlocking {
        val requestId = "UI_PRINT-1700003705000-37050002"
        val plan = textPlan(requestId)
        val outcome = SubmitRoad.drive {
            PrinterRepository(context).submitCanonicalPrintPlan(
                printer(),
                plan,
                pageRangeFor = { "All" }
            )
        }
        assertTrue("the submit was expected to be refused, was $outcome", outcome is SubmitOutcome.Refused)

        val written = PrintJourney.recent()
        val refusal = written.filter { it.startsWith("journey=$requestId ") }
        assertTrue("a refused job left no line at all: $written", refusal.isNotEmpty())
        assertTrue(
            "the refusal was recorded, but not as the refusal step: $refusal",
            refusal.any { it.contains("step=${JourneyLog.Step.REFUSAL.name}") }
        )
    }
}
