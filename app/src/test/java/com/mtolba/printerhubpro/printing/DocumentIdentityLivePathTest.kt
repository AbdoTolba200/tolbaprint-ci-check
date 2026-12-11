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
import com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable
import com.mtolba.printerhubpro.repo.PrinterRepository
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
 * The document-identity refusal, driven through the submit path instead of through the verifier.
 *
 * Why this file exists: the app had a check for "this document lost a page", a policy that refuses the send
 * when it does, and a sentence written for the person who would read it, and none of it ran on any road a job
 * takes. DocumentIdentity.verify had exactly one caller in app/src/main, TolbaPrintDocumentAdapter.onWrite, and
 * onWrite was reached by nothing, because the only thing that ever called PrintManager.print was
 * AndroidPrintDispatcher.printFile and nothing called that. DocumentIdentityTest was green the whole time,
 * because a test that calls the verifier directly passes whether or not anything calls it. That is the witness
 * shape that let the hole exist, so the witnesses here do not use it.
 *
 * Both of those have since gone: the framework adapter left the tree, and verify went with it, so what remains
 * is verifyPageCount, called from the submit path these tests drive.
 *
 * What these tests drive: PrinterRepository.submitCanonicalPrintPlan, the same entry the Flutter confirm screen
 * reaches through the bridge, with a real plan and a real file on disk. The gate sits in printPreparedFiles
 * where the bytes and the claim are both in hand, so the refusal is asked for by the road and not by the test.
 *
 * The mutation that must make the first test red: deleting the identity block from printPreparedFiles. The
 * submit then reaches the transport, which in this JVM process fails with "Rust runtime is required for RAW
 * transport" - a failure, not a refusal, and not this code.
 *
 * What these tests do not prove: that the gate sees a document the app itself prepared wrongly on a device
 * (this JVM has no PdfRenderer), and that a real printer refuses to print. The first is the claim side
 * (pageCountOf) and it is exercised here through the pageCount the plan carries; the second is a device run.
 *
 * The four negatives are not end-to-end, and a green here must not be read as if they were. Each proves one
 * thing: that the identity gate does not refuse its file. It is proved twice, because the two halves fail for
 * different reasons. The decision half calls DocumentIdentity.verifyPageCount and DocumentSendPolicy.decide -
 * the same two calls printPreparedFiles makes, with the same arguments - so it holds whatever the road past
 * the gate does next. The road half drives the submit and reports what actually happened there: past the gate
 * the submit goes on into the native discovery engine, which is not loaded in a JVM, so it throws
 * com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable. That throw is the evidence the file was let
 * through and the submit failed for a reason that has nothing to do with pages. It is not evidence that a job
 * was submitted, and none of these four tests may be quoted as one. The dependency on
 * DiscoveryChannelUnavailable is named here on purpose: if the road changes, the road half goes red and the
 * decision half is what keeps the row's claim standing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class DocumentIdentityLivePathTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** RAW on an address nothing answers on: the send can only fail, so a refusal cannot be mistaken for one. */
    private fun printer() = PrinterDevice(
        id = "p-doc-identity",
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

    /** A PDF whose page objects carry /MediaBox, built here so the file's own bytes can be counted. */
    private fun pdf(vararg sizesPt: String): ByteArray {
        val objects = ArrayList<String>()
        objects.add("<< /Type /Catalog /Pages 2 0 R >>")
        val kids = sizesPt.indices.joinToString(" ") { "${3 + it} 0 R" }
        objects.add("<< /Type /Pages /Count ${sizesPt.size} /Kids [$kids] >>")
        sizesPt.forEach { size ->
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $size] >>")
        }
        val out = StringBuilder("%PDF-1.7\n")
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { index, body ->
            offsets[index] = out.length
            out.append("${index + 1} 0 obj\n$body\nendobj\n")
        }
        val xref = out.length
        out.append("xref\n0 ${objects.size + 1}\n")
        out.append("0000000000 65535 f \n")
        objects.indices.forEach { index ->
            out.append(String.format("%010d %05d n \n", offsets[index], 0))
        }
        out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }

    /**
     * A plan for one prepared file, carrying [claimedPages] as the count the app reports for it. The claim is
     * the plan's own number on purpose: that is the number the screen showed and the job row will carry.
     */
    private fun plan(
        printer: PrinterDevice,
        displayName: String,
        mimeType: String,
        bytes: ByteArray,
        claimedPages: Int,
        requestId: String
    ): CanonicalPrintPlan {
        val temp = File.createTempFile("doc_identity_", displayName.substringAfterLast('.', "bin"))
        temp.writeBytes(bytes)
        return buildCanonicalPrintPlan(
            printer = printer,
            selectedProtocol = PrinterProtocol.RAW,
            requestedPayload = payload(),
            executionPath = PrintExecutionPath.DIRECT_BACKEND,
            sourceUris = emptyList(),
            selectedPages = emptySet(),
            totalPages = claimedPages,
            pageRangeText = "All",
            preparedDocuments = listOf(
                CanonicalPreparedDocument(
                    displayName = displayName,
                    mimeType = mimeType,
                    sizeBytes = temp.length(),
                    tempFile = temp,
                    pageCount = claimedPages
                )
            ),
            requestId = requestId
        ).copy(confirmed = true)
    }

    private fun usageFile() = File(context.filesDir, "print-usage-outcomes.tsv")

    /**
     * The decision, asserted directly: the two calls printPreparedFiles makes, with the same arguments. This is
     * the half that holds if the road past the gate changes.
     */
    private fun assertIdentityDoesNotRefuse(bytes: ByteArray, claimedPages: Int) {
        val check = DocumentIdentity.verifyPageCount(bytes, claimedPages)
        val decision = DocumentSendPolicy.decide(check)
        assertFalse(
            "the identity gate refuses this file ($check), and this witness exists to prove it does not",
            decision is DocumentSendPolicy.Decision.Refuse
        )
    }

    /**
     * The road, for a file the gate must let through. Past the gate the submit reaches the native discovery
     * engine, which is not loaded in this JVM, so it dies there with DiscoveryChannelUnavailable. Two shapes are
     * checked: a failed Result and a throw, because which one the repository answers with is not this test's
     * subject. What must never happen is the gate refusing the file.
     */
    private suspend fun assertSubmitDiedPastTheGate(printer: PrinterDevice, plan: CanonicalPrintPlan) {
        val outcome = SubmitRoad.drive {
            PrinterRepository(context).submitCanonicalPrintPlan(printer, plan, pageRangeFor = { "All" })
        }
        assertFalse(
            "the identity gate refused a file it must let through: $outcome",
            outcome is SubmitOutcome.Refused
        )
        assertTrue(
            "expected the submit to die past the gate, in the native discovery engine this JVM does not have, " +
                "and got $outcome",
            outcome is SubmitOutcome.NativeEngineMissing
        )
    }

    @Test
    fun `a document holding fewer pages than the app claims is refused before anything is sent`() = runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        usageFile().delete()
        val printer = printer()
        // Three pages claimed, two in the file: the page that went missing is the loss the policy refuses on.
        val plan = plan(
            printer = printer,
            displayName = "two-of-three.pdf",
            mimeType = "application/pdf",
            bytes = pdf("595 842", "595 842"),
            claimedPages = 3,
            requestId = "UI_PRINT-1700000009100-docidentity1"
        )

        val outcome = SubmitRoad.drive {
            repo.submitCanonicalPrintPlan(printer, plan, pageRangeFor = { "All" })
        }

        val error = (outcome as? SubmitOutcome.Refused)?.error
        assertTrue(
            "expected the identity refusal, got $outcome",
            error is PrintRefused
        )
        val refused = error as PrintRefused
        assertEquals("the refusal lost its code", DocumentSendPolicy.CODE_PAGES_MISSING, refused.code)
        assertEquals(
            "the refusal lost its own sentence",
            DocumentSendPolicy.sentence(DocumentIdentity.Check.PagesMissing(2, 3)),
            refused.message
        )
        assertEquals(
            "a submit refused before anything was sent was written to the history",
            0,
            AppDatabase.get(context).printJobDao().getAllOnce().size
        )
        assertNotEquals(
            "registerFailure ran - the tracking record for this request says FAILED",
            JobStatus.FAILED,
            JobTrackingEngine.snapshot(plan.requestId)?.state
        )
        assertTrue(
            "a refused submit was written to the learning store as a failed job",
            !usageFile().exists()
        )
    }

    @Test
    fun `a document holding the pages the app claims is not refused`() = runBlocking {
        val printer = printer()
        val bytes = pdf("595 842", "595 842")
        assertIdentityDoesNotRefuse(bytes, claimedPages = 2)
        val plan = plan(
            printer = printer,
            displayName = "two-of-two.pdf",
            mimeType = "application/pdf",
            bytes = bytes,
            claimedPages = 2,
            requestId = "UI_PRINT-1700000009101-docidentity2"
        )

        assertSubmitDiedPastTheGate(printer, plan)
    }

    @Test
    fun `a file holding more page objects than the app claims is not refused`() = runBlocking {
        val printer = printer()
        // One page claimed, two page objects in the file. That is not a missing page, and the check must not
        // turn it into one: the bytes are the person's own document, and a refusal here would take away a job
        // the app printed before this gate existed.
        val bytes = pdf("595 842", "595 842")
        assertIdentityDoesNotRefuse(bytes, claimedPages = 1)
        val plan = plan(
            printer = printer,
            displayName = "one-of-two-objects.pdf",
            mimeType = "application/pdf",
            bytes = bytes,
            claimedPages = 1,
            requestId = "UI_PRINT-1700000009103-docidentity4"
        )

        assertSubmitDiedPastTheGate(printer, plan)
    }

    @Test
    fun `a file that keeps its objects in streams is not refused on a short count`() = runBlocking {
        val printer = printer()
        // Three pages claimed, two page dictionaries this reader can see, and the file says it keeps objects in
        // streams: the count is short because the reader cannot see all of it, not because a page went missing.
        val streamed = pdf("595 842", "595 842") + "\n% /ObjStm 1 0 R\n".toByteArray(Charsets.ISO_8859_1)
        assertIdentityDoesNotRefuse(streamed, claimedPages = 3)
        val plan = plan(
            printer = printer,
            displayName = "streamed.pdf",
            mimeType = "application/pdf",
            bytes = streamed,
            claimedPages = 3,
            requestId = "UI_PRINT-1700000009104-docidentity5"
        )

        assertSubmitDiedPastTheGate(printer, plan)
    }

    @Test
    fun `a document this reader cannot count is not refused`() = runBlocking {
        val printer = printer()
        // A text file: not a PDF, so the page objects it does not have are not a page that went missing. The
        // warning half of the policy is the honest answer here, and the send goes ahead.
        val bytes = "a letter that is not a pdf\n".toByteArray()
        assertIdentityDoesNotRefuse(bytes, claimedPages = 1)
        val plan = plan(
            printer = printer,
            displayName = "letter.txt",
            mimeType = "text/plain",
            bytes = bytes,
            claimedPages = 1,
            requestId = "UI_PRINT-1700000009102-docidentity3"
        )

        assertSubmitDiedPastTheGate(printer, plan)
    }
}
