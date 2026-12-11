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
 * The document-identity gate on the uri road, driven through `PrinterRepository.printFiles`.
 *
 * Why this file exists: the gate that refuses a document holding fewer pages than the app claims used to live
 * only in printPreparedFiles, and printFiles - the door that reads its own bytes from a Uri - had none. A hole
 * closed on one door and open on the next one is not closed, so the same question is asked here, and this test
 * is the witness that the road asks it. [DocumentIdentityLivePathTest] is the same question on the prepared-file
 * road; neither test stands in for the other, because the two roads read their bytes and their claim from
 * different places.
 *
 * What these tests drive: `printFiles` itself, with a real file on disk and a real ContentResolver, on a printer
 * address nothing answers on - so a send can only fail, and a refusal cannot be mistaken for one.
 *
 * The claim, and the one thing this test cannot show on a JVM: on a device the claim is the count the platform's
 * own PDF reader reports for the Uri (PdfRenderer, PrinterRepository.pageCountOf(uri, mimeType)). Robolectric
 * 4.13 ships no PdfRenderer shadow - the same limit RecoveryReachTest and DocumentIdentityLivePathTest already
 * record - so the platform answers 0 here and no question could be asked. The `pageCountFor` parameter exists for
 * exactly this: it hands the road the claim a test cannot make the platform produce, the way a prepared-file
 * submit carries its claim in the plan. So this test proves the road asks the question, decides on the answer and
 * refuses; it does not prove that PdfRenderer reports the right count, which is a device fact.
 *
 * The mutation that must make the first test red: deleting the document-identity block from printFiles. The send
 * then reaches the transport, which in this JVM process fails with the Rust runtime missing - a failure, not this
 * refusal.
 *
 * The two negatives are not end-to-end and must not be read as if they were. Each proves one thing: the identity
 * gate does not refuse its file. It is proved twice. The decision half calls DocumentIdentity.verifyPageCount and
 * DocumentSendPolicy.decide - the same two calls the gate makes, with the same arguments - so it holds whatever
 * the road past the gate does next. The road half goes through [SubmitRoad] and reports what actually happened
 * there: past the gate the submit reaches the native discovery engine, which is not loaded in a JVM, so it ends
 * with com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable. That is the evidence the file was let
 * through and the submit failed for a reason that has nothing to do with pages. It is not evidence that a job was
 * submitted, and no test here may be quoted as one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PrintFilesIdentityGateTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** RAW on an address nothing answers on: the send can only fail, so a refusal cannot be mistaken for one. */
    private fun printer() = PrinterDevice(
        id = "p-files-identity",
        name = "No Answer",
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

    private fun fileOf(name: String, bytes: ByteArray): Uri {
        val temp = File.createTempFile("files_identity_", "_$name")
        temp.writeBytes(bytes)
        return Uri.fromFile(temp)
    }

    private fun pdfFile(name: String, vararg sizesPt: String): Uri = fileOf(name, pdf(*sizesPt))

    /**
     * The decision, asserted directly: the two calls printFiles makes at the gate, with the same arguments. This
     * is the half that holds if the road past the gate changes again.
     */
    private fun assertIdentityDoesNotRefuse(bytes: ByteArray, claimedPages: Int) {
        val check = DocumentIdentity.verifyPageCount(bytes, claimedPages)
        val decision = DocumentSendPolicy.decide(check)
        assertFalse(
            "the identity gate refuses this file ($check), and this witness exists to prove it does not",
            decision is DocumentSendPolicy.Decision.Refuse
        )
    }

    private fun usageFile() = File(context.filesDir, "print-usage-outcomes.tsv")

    @Test
    fun `a file holding fewer pages than the claim is refused on the uri road`() = runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        usageFile().delete()
        val printer = printer()
        // Two pages in the file, three claimed: the page that went missing is the loss the policy refuses on.
        val uri = pdfFile("two-of-three.pdf", "595 842", "595 842")

        val outcome = SubmitRoad.drive {
            repo.printFiles(
                printer,
                context.contentResolver,
                listOf(uri),
                PrinterProtocol.RAW,
                payload("FILES-1700000009200-identity1"),
                pageCountFor = { _, _ -> 3 }
            )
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
            JobTrackingEngine.snapshot("FILES-1700000009200-identity1")?.state
        )
        assertTrue(
            "a refused submit was written to the learning store as a failed job",
            !usageFile().exists()
        )
    }

    @Test
    fun `a file holding the pages the claim names is not refused`() = runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        usageFile().delete()
        val printer = printer()
        val bytes = pdf("595 842", "595 842")
        assertIdentityDoesNotRefuse(bytes, claimedPages = 2)
        val uri = fileOf("two-of-two.pdf", bytes)

        val outcome = SubmitRoad.drive {
            repo.printFiles(
                printer,
                context.contentResolver,
                listOf(uri),
                PrinterProtocol.RAW,
                payload("FILES-1700000009201-identity2"),
                pageCountFor = { _, _ -> 2 }
            )
        }

        assertFalse(
            "the identity check refused a document that holds the pages the app claims: $outcome",
            outcome is SubmitOutcome.Refused
        )
        assertTrue(
            "expected the road to die past the gate in the native discovery engine this JVM does not have, " +
                "and got $outcome",
            outcome is SubmitOutcome.NativeEngineMissing
        )
    }

    @Test
    fun `no claim asks no question`() = runBlocking {
        val repo = PrinterRepository(context)
        AppDatabase.get(context).printJobDao().clearAll()
        usageFile().delete()
        val printer = printer()
        val bytes = pdf("595 842", "595 842")
        val uri = fileOf("unclaimed.pdf", bytes)

        // 0 is the app's word for "not known", which is what a file this JVM cannot count reports. Nothing is
        // compared against nothing: a gate that turned a missing claim into a refusal would refuse every file
        // whose count could not be read, which is a new way to lose a job rather than a protection. The claim the
        // decision half asks is the same one: a claim of 0 must not be read as "this file has no pages".
        assertIdentityDoesNotRefuse(bytes, claimedPages = 0)

        val outcome = SubmitRoad.drive {
            repo.printFiles(
                printer,
                context.contentResolver,
                listOf(uri),
                PrinterProtocol.RAW,
                payload("FILES-1700000009202-identity3"),
                pageCountFor = { _, _ -> 0 }
            )
        }

        assertFalse(
            "a file with no claim was refused on a page count: $outcome",
            outcome is SubmitOutcome.Refused
        )
        assertTrue(
            "expected the road to die past the gate in the native discovery engine this JVM does not have, " +
                "and got $outcome",
            outcome is SubmitOutcome.NativeEngineMissing
        )
    }
}
