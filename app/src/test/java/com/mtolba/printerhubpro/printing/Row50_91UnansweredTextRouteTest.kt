package com.mtolba.printerhubpro.printing

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.JobTransport
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.jobTransport
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
 * is the control - the same submit carrying the answer gets past the gate and is routed as text.
 *
 * WHY THESE ASSERT WHERE THEY DO. The first version of this file called the repository and expected an
 * [OfficeRefused] back. It never got one, and the reason is a fact about the order of the real path rather
 * than about the gate: the real repository reaches the native engine's IPP error-code probe before the office
 * decision is ever evaluated, and a JVM unit-test process has no native engine, so the call dies with
 * DiscoveryChannelUnavailable long before the refusal exists. A fake-repo test would hide the same thing, so
 * the gate is asserted at the two functions the send path itself calls, with the repository's own arguments,
 * and "nothing is sent" is asserted on the one marker the send path leaves behind.
 *
 * THE GAP THIS LEAVES, stated so nobody counts it as covered: the real-repository path through the office gate
 * has no run witness in CI. androidtest-compile only compiles the instrumented sources; no job in the workflow
 * runs them on a device. The gate's behaviour is witnessed here, the wiring from the repository entry point to
 * it is not.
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

    /** The answer a submit carries, composed by the same two functions the send path calls. */
    private fun carried(argument: Boolean?, planConfirmed: Boolean): Boolean =
        OfficePrintPlan.textRouteApproved(
            OfficePrintPlan.textAnswerFrom(argument, planConfirmed),
            planConfirmed
        )

    /** The route decision, called with the repository's own arguments for this printer and this file. */
    private fun decide(printer: PrinterDevice, carried: Boolean) = OfficePrintPlan.prepare(
        name = "q3.docx",
        bytes = docx(),
        protocol = PrinterProtocol.RAW,
        isNetwork = printer.jobTransport() == JobTransport.NETWORK,
        advertised = OfficePrintPlan.advertisedFormats(printer.capabilitiesJson),
        textApproved = carried
    )

    @Test
    fun `a submit that carried no answer is refused, and nothing is sent`() = runBlocking {
        val printer = printer()
        val requestId = "UI_PRINT-1700000009100-50b09101"
        val plan = planFile(printer, "q3.docx", requestId)
        val outcome = PrinterRepository(context).submitCanonicalPrintPlan(
            printer,
            plan,
            pageRangeFor = { "All" }
        )
        assertTrue("the submit was expected to fail", outcome.isFailure)

        // "Nothing is sent", asserted on what the send path leaves behind rather than on an exception: the send
        // entry is the first stage that means bytes were on their way, so a job that never reached it was never
        // sent. Asserting that something threw would also be satisfied by a refusal raised after the send, which
        // is the bug this row exists to prevent.
        val stage = JobTrackingEngine.snapshot(requestId)?.state
        assertFalse(
            "the job reached $stage, which means the send path was entered",
            stage == JobStatus.SPOOLING || stage == JobStatus.SUBMITTED || stage == JobStatus.PRINTING
        )
        // And the live entry is gone rather than resting at QUEUED. A snapshot left behind offers a queue reader a
        // job that never became one - the same defect as the journal claiming a send, one layer down. Asserted as an
        // absence so that a clearing call which quietly stopped working fails here.
        assertNull(
            "a refused submit left a live tracking entry at ${JobTrackingEngine.snapshot(requestId)?.state}",
            JobTrackingEngine.snapshot(requestId)
        )

        // And the decision refuses, at the same two functions with the same arguments the send path uses.
        val answer = carried(argument = null, planConfirmed = true)
        assertFalse("an absent answer must not be read as the plan's confirmation", answer)
        val decided = decide(printer, answer)
        assertTrue("expected the refusal, got $decided", decided is OfficePrintPlan.Plan.Refused)
        assertEquals("TEXT_ROUTE_NOT_APPROVED_DOCX", (decided as OfficePrintPlan.Plan.Refused).reason)
    }

    @Test
    fun `the same submit carrying the answer gets past the gate`() {
        val printer = printer()
        val answer = carried(argument = true, planConfirmed = true)
        assertTrue("the answer must survive to the gate", answer)
        val decided = decide(printer, answer)
        // The positive half is the one that stops this file from passing because everything is refused.
        assertTrue("expected the text route, got $decided", decided is OfficePrintPlan.Plan.Text)
        assertTrue(
            "the text route must carry the document's own words",
            (decided as OfficePrintPlan.Plan.Text).text.contains("Hello letter")
        )
    }
}
