package com.mtolba.printerhubpro.printing

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.AppSettings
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

/**
 * Row 37.5: one correlation id for a print journey and one structured line per transition, written by the
 * flow that takes the transition.
 *
 * JourneyLogTest proves the builder: a valid id, redaction, a malformed id refused. It cannot prove the app
 * ever calls it - and before this the app never did. These tests drive the real objects: the flow controller
 * the UI holds, and the repository entry point production calls, with the same request id carried through.
 *
 * What it does not cover: the Flutter MethodChannel hop, which has no handler object to call (the only
 * setMethodCallHandler is inside FlutterFrontendActivity), and the orchestrator step, which lives in
 * PrintPlanService's decision path and has no request id to be looked up by.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row37_5JourneyLinesAcrossTheFlowTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun printer() = PrinterDevice(
        id = "p-journey",
        name = "Journey",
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

    private fun stepsFor(id: String): List<String> =
        PrintJourney.recent()
            .filter { it.startsWith("journey=$id ") }
            .mapNotNull { Regex("step=([A-Z_]+)").find(it)?.groupValues?.get(1) }

    /**
     * The flow's own two transitions, driven through the object the UI holds. Mutation that must make it
     * fail: dropping either record call, or minting an id of its own instead of the request id it was given.
     */
    @Test
    fun `the flow writes one journey id from the submit to the answer`() {
        PrintJourney.clear()
        val flow = PrintFlowController(printer(), AppSettings())
        val id = "UI_PRINT-1700000000000-abcdef12"

        flow.markSubmissionStarted(id)
        flow.markSubmissionCompleted(id, null)

        assertEquals(listOf("UI_SELECTION", "UI_RESPONSE"), stepsFor(id))
        assertEquals(1, PrintJourney.recent().count { "step=UI_RESPONSE" in it && "outcome=ok" in it })
    }

    /** A refused answer is a line too, and it says so. */
    @Test
    fun `a failed answer is written as failed`() {
        PrintJourney.clear()
        val flow = PrintFlowController(printer(), AppSettings())
        val id = "UI_PRINT-1700000000002-abcdef56"

        flow.markSubmissionStarted(id)
        flow.markSubmissionCompleted(id, "فشلت الطباعة")

        val answer = PrintJourney.recent().last()
        assertTrue(answer, "step=UI_RESPONSE" in answer)
        assertTrue(answer, "outcome=failed" in answer)
    }

    /**
     * An id the journey cannot be tied to writes nothing rather than a line under an invented one - the same
     * rule JourneyLogTest holds the builder to, proved here at the flow.
     */
    @Test
    fun `a malformed request id writes no line`() {
        PrintJourney.clear()
        val flow = PrintFlowController(printer(), AppSettings())

        flow.markSubmissionStarted("bad id!")
        flow.markSubmissionCompleted("bad id!", "x")

        assertTrue(PrintJourney.recent().toString(), PrintJourney.recent().isEmpty())
    }

    /**
     * The repository's transitions, through the entry point production calls, under the id the flow started
     * with. The send cannot reach a printer on a JVM, so the journey ends in the failure line - which is the
     * point: the journey says where it stopped.
     */
    @Test
    fun `the repository writes its transitions under the flow's own id`() = runBlocking {
        PrintJourney.clear()
        val printer = printer()
        val id = "UI_PRINT-1700000000001-abcdef34"
        val flow = PrintFlowController(printer, AppSettings())
        flow.markSubmissionStarted(id)

        val temp = File.createTempFile("journey", ".pdf").apply {
            writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46))
        }
        val plan = buildCanonicalPrintPlan(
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
                    displayName = "journey.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 4,
                    tempFile = temp,
                    pageCount = 1
                )
            ),
            requestId = id
        )
        val repo = PrinterRepository(context)
        val outcome = runCatching { repo.submitCanonicalPrintPlan(printer, plan, pageRangeFor = { "All" }) }
        flow.markSubmissionCompleted(id, outcome.exceptionOrNull()?.message)

        val steps = stepsFor(id)
        assertTrue("expected the repository transition, got $steps", "REPOSITORY" in steps)
        // The send never reaches a transport here, and that is correct: this test builds its printer as a
        // plain object and never saves it, so the guard's recheck finds no candidate, records
        // PRINTER_CHANGED and stops the job before the candidate loop - which is the only place a
        // TRANSPORT line exists. What was wrong was the journey, not the decision: the refusal logged
        // under the submission key, which carries pipes by construction, and TraceIdRules refuses a
        // pipe, so the refusal was dropped and a stopped job said nothing at all. It has its own step
        // now, under the flow's id.
        assertTrue("expected the refusal, got $steps", "REFUSAL" in steps)
        assertTrue("expected the screen's answer, got $steps", "UI_RESPONSE" in steps)
        // One journey, one id: a line under any other id would be a second journey.
        val ids = PrintJourney.recent().map { it.substringAfter("journey=").substringBefore(" ") }.toSet()
        assertEquals(setOf(id), ids)
    }
}
