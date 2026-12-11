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
import java.io.File

/**
 * 37.5: one correlation id for the journey, and a structured line for each transition.
 *
 * The witness drives the road production calls - submitCanonicalPrintPlan - and then reads what was
 * actually written, through PrintJourney.recent(), rather than calling the logger and asking it about
 * itself. The id the caller started with has to be the id on the line: that is what makes the journey one
 * journey, and a line written under an id of the repository's own choosing fails it. A submit that stops
 * has to leave a line too, under the flow's own id, because a journey that stops is the case where the
 * person most needs to see where it stopped.
 *
 * WHERE THE ROAD STOPS, because the previous cut of this file asserted a stopping point and the road had
 * moved under it. The first test sends a confirmed plan and does NOT assert how the road ended - on this
 * tree it stops at the native discovery engine, which a JVM does not have, or at the decision gate if the
 * plan's answer is missing; either way nothing is submitted, and the row is about the line, not about the
 * stopping point. The second test sends an unconfirmed plan on purpose: that road stops at the
 * plan-confirmation gate with PRINT_DECISION_CHANGED, and the line it leaves under the flow's own id at
 * the REFUSAL step is the claim. Neither test asserts a job was sent.
 *
 * What this does NOT prove. Redaction: JourneyLogTest owns it, and the lines these roads write carry a
 * printer name and counts, not a credential. The UI and channel steps of the journey, which the Flutter
 * side writes. And any printer.
 *
 * Mutations: make printPreparedFiles use nextSubmissionId() instead of the payload's requestTraceId for
 * the journey line and the first test reds, under an id nobody asked for; drop the journey line from
 * logRefusal and the second reds.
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

    /** A plan with one prepared PDF, the shape the confirm screen submits. */
    private fun pdfPlan(requestId: String): CanonicalPrintPlan {
        val temp = File.createTempFile("row37_5", ".pdf")
        temp.writeBytes("%PDF-1.4\n%%EOF\n".toByteArray())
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
                    displayName = "row37_5.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = temp.length(),
                    tempFile = temp,
                    pageCount = 1
                )
            ),
            requestId = requestId
        )
    }

    @Test
    fun `the repository's transition is written under the id the caller started with`() = runBlocking {
        val requestId = "UI_PRINT-1700003705000-37050001"
        val plan = pdfPlan(requestId).copy(confirmed = true)
        val outcome = SubmitRoad.drive {
            PrinterRepository(context).submitCanonicalPrintPlan(
                printer(),
                plan,
                pageRangeFor = { "All" }
            )
        }
        // Not the claim: which line the road stopped on is this tree's business, and it moves. The
        // claim is that nothing was sent and that the journey says what happened, under one id.
        assertTrue("the road returned a value, so something was submitted: $outcome", outcome !is SubmitOutcome.Ok)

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
    fun `a submit the gate refuses leaves a line under the flow's own id`() = runBlocking {
        val requestId = "UI_PRINT-1700003705000-37050002"
        val plan = pdfPlan(requestId)
        val outcome = SubmitRoad.drive {
            PrinterRepository(context).submitCanonicalPrintPlan(
                printer(),
                plan,
                pageRangeFor = { "All" }
            )
        }
        assertTrue("a plan with no confirmation answer was submitted: $outcome", outcome !is SubmitOutcome.Ok)

        val written = PrintJourney.recent()
        val refusal = written.filter { it.startsWith("journey=$requestId ") }
        assertTrue("a refused submit left no line at all: $written", refusal.isNotEmpty())
        assertTrue(
            "the stop was recorded, but not as the refusal step: $refusal",
            refusal.any { it.contains("step=${JourneyLog.Step.REFUSAL.name}") }
        )
    }
}
