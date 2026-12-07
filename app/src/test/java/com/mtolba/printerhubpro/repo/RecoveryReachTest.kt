package com.mtolba.printerhubpro.repo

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
import com.mtolba.printerhubpro.network.PrinterSendFreeze
import com.mtolba.printerhubpro.printing.CanonicalPreparedDocument
import com.mtolba.printerhubpro.printing.CanonicalPrintPlan
import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.PrintRecoveryAudit
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner
import com.mtolba.printerhubpro.printing.PrinterSendsFrozenRefused
import com.mtolba.printerhubpro.printing.buildCanonicalPrintPlan
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * 36.4 / 34.19 / 34.25: the recovery plan the screen shows is reachable, and an approval goes through
 * the repository to the send entry, which is where a frozen printer stops it.
 *
 * The checkpoint is seeded through the production serialisation (the same JSON FileCheckpointStore
 * writes and reads, into filesDir/job_checkpoints.json), the repository is the real one over the
 * app's own database, and the refusal asserted here is the send entry's own
 * [PrinterSendsFrozenRefused], not a mock's counter.
 *
 * What this cannot reach, and why: on an approval the repository builds the part through
 * buildPreparedSelectionForSubmit (PrinterRepository.kt:717), which counts the pages of the source
 * with android.graphics.pdf.PdfRenderer (:8219). Robolectric 4.13 ships no shadow for PdfRenderer -
 * this tree's own tests say page counting needs a device (Row32_2PageAnalysisTest:10,
 * Row8_1_8_14_PdfJpegSupportTest:10) - so the JVM run stops at PREPARE_FAILED before the freeze is
 * ever consulted. The last hop is therefore listed as a device-stage check on
 * ROW_PDF_ARABIC_DEVICE_STAGE.md, and the send entry's refusal is entered one link later, at
 * startRecoveryPart, with a part plan built here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RecoveryReachTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun journalFile() = File(context.filesDir, "job_checkpoints.json")

    /**
     * One FAILED checkpoint, written in the shape FileCheckpointStore reads: a plan of one copy of two
     * pages, nothing submitted, and the needs recorded so a recovery plan can be built from it.
     */
    private fun seedFailedJob(key: String, printerId: String) {
        val entry = JSONObject()
            .put("key", key)
            .put("printerId", printerId)
            .put("stage", "FAILED")
            .put("attempt", 1)
            .put("updatedAtMs", System.currentTimeMillis())
            .put("detail", "stopped before any page was submitted")
            .put(
                "progress",
                JSONObject()
                    .put("copies", 1)
                    .put("pagesPerCopy", 2)
                    .put("lastSubmittedUnit", 0)
                    .put("lastAcceptedUnit", 0)
                    .put("lastConfirmedUnit", 0)
            )
            .put("needs", JSONObject().put("pages", 2).put("copies", 1).put("wantsDuplex", false))
            .put("hasPlan", true)
        journalFile().parentFile?.mkdirs()
        journalFile().writeText(JSONArray().put(entry).toString())
    }

    private fun entries(): JSONArray = JSONArray(journalFile().readText())

    private fun entryFor(key: String): JSONObject? {
        val all = entries()
        for (i in 0 until all.length()) {
            val entry = all.optJSONObject(i) ?: continue
            if (entry.optString("key") == key) return entry
        }
        return null
    }

    private fun savedPrinter(id: String, name: String) = PrinterDevice(
        id = id,
        name = name,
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
        paperSize = PaperSize.UNKNOWN,
        quality = PrintQuality.UNKNOWN,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "عادي"
    )

    /** The plan the screen would have shown: two units missed the paper, the alternate is the target. */
    private fun planFor(key: String, originalPrinterId: String, target: PrinterDevice) =
        PrintRecoveryPlanner.Plan(
            jobId = key,
            targetPrinterId = target.id,
            targetPrinterName = target.name,
            toResend = listOf(
                PrintRecoveryPlanner.UnitKey(copyIndex = 0, pageIndex = 0, sequenceIndex = 0),
                PrintRecoveryPlanner.UnitKey(copyIndex = 0, pageIndex = 1, sequenceIndex = 1)
            ),
            confirmed = emptyList(),
            unknown = emptyList(),
            copiesCompleted = 0,
            copiesUntouched = listOf(0),
            duplicateRisk = false,
            needsUserApproval = true,
            autoContinueAllowed = false,
            orderPreserved = true,
            evidenceLevel = PrintRecoveryPlanner.EvidenceLevel.PAGE,
            evidenceStale = false,
            mismatches = emptyList(),
            reasons = emptyList(),
            audit = emptyList(),
            idempotencyKeys = emptyList(),
            originalPrinterId = originalPrinterId
        )

    private fun partPlanFor(key: String, target: PrinterDevice) = buildCanonicalPrintPlan(
        printer = target,
        selectedProtocol = PrinterProtocol.RAW,
        requestedPayload = payload(),
        executionPath = PrintExecutionPath.DIRECT_BACKEND,
        sourceUris = emptyList(),
        selectedPages = setOf(1, 2),
        totalPages = 2,
        pageRangeText = "All",
        preparedDocuments = listOf(
            CanonicalPreparedDocument(
                displayName = "recovery-$key.pdf",
                mimeType = "application/pdf",
                sizeBytes = 1024,
                pageCount = 2
            )
        )
    )

    @After
    fun tearDown() {
        PrinterSendFreeze.clearForTest()
    }

    /**
     * The decline half of 34.25: the answer is recorded on the job, no part is written, nothing is
     * sent, and the job does not join a group.
     */
    @Test
    fun `a declined plan is recorded on the job and sends nothing`() = runBlocking {
        val key = "recovery-decline-${System.nanoTime()}"
        val printer = savedPrinter("p-decline-${System.nanoTime()}", "Stopped printer")
        seedFailedJob(key, printer.id)
        val repo = PrinterRepository(context)
        repo.upsertPrinterRaw(printer)

        val result = repo.answerRecoveryPlan(key, approved = false)

        assertTrue(
            "a decline is an answer, not a failure: ${result.exceptionOrNull()?.message}",
            result.isSuccess
        )
        val entry = entryFor(key)
        assertNotNull("the job must still be in the journal", entry)
        val approvals = entry!!.getJSONArray("approvals")
        assertEquals("one answer, recorded once", 1, approvals.length())
        assertEquals("DECLINED", approvals.getJSONObject(0).getString("answer"))
        assertEquals("a declined plan writes no part", 1, entries().length())
        assertFalse("and the job joins no group", entry.has("groupKey"))
    }

    /**
     * 36.4 / 34.19, the mechanism this app really implements: the approved part is journaled into the
     * original job's group, the original's own record survives intact, and the part is aimed at the
     * plan's target printer rather than the original's. The send entry then refuses it because that
     * target is frozen.
     */
    @Test
    fun `an approved part joins the original group and is sent to the plan's target, which refuses it while frozen`() =
        runBlocking {
            val key = "recovery-frozen-${System.nanoTime()}"
            val original = savedPrinter("p-original-${System.nanoTime()}", "Original printer")
            val alternate = savedPrinter("p-alternate-${System.nanoTime()}", "Alternate printer")
            seedFailedJob(key, original.id)
            val repo = PrinterRepository(context)
            repo.upsertPrinterRaw(original)
            repo.upsertPrinterRaw(alternate)
            PrinterSendFreeze.clearForTest()
            PrinterSendFreeze.freeze(alternate.id, "did not answer")

            val plan = planFor(key, original.id, alternate)
            val partPlan = partPlanFor(key, alternate)

            // The page-range dedup rule is the engine's, and this JVM has no loaded engine. This test is
            // about orchestration, so it hands the send path a seam for that one dependency and keeps the
            // rest of the path real. SubmitPageRangeEngineDefaultTest is what keeps the production
            // default on the engine, so the seam cannot quietly become the only path.
            val pageRangeCalls = mutableListOf<CanonicalPrintPlan>()
            val result = repo.startRecoveryPart(
                key,
                plan,
                PrintRecoveryAudit.Approval.GRANTED,
                partPlan,
                pageRangeFor = { part -> pageRangeCalls += part; "All" }
            )

            val failure = result.exceptionOrNull()
            assertTrue(
                "expected the send entry's own refusal, got $failure",
                failure is PrinterSendsFrozenRefused
            )
            assertTrue(
                "the send path must take the page-range seam this test hands it, not the engine",
                pageRangeCalls.isNotEmpty()
            )
            assertEquals(
                "the part must be aimed at the plan's target printer, not the original's",
                alternate.id,
                (failure as PrinterSendsFrozenRefused).printerId
            )

            // 34.19: the part is a member of the original's group, and the original's own record is
            // still there, unchanged apart from the group it now belongs to.
            val entry = entryFor(key)
            assertNotNull("the original job must still be readable", entry)
            assertEquals("the original keeps its printer", original.id, entry!!.getString("printerId"))
            assertEquals("the original keeps its stage", "FAILED", entry.getString("stage"))
            assertEquals("the original keeps its needs", 2, entry.getJSONObject("needs").getInt("pages"))
            assertEquals("the original is the group's first member", key, entry.getString("groupKey"))
            assertEquals(0, entry.getInt("partIndex"))
            assertEquals(
                "no part was journaled for a send that never started",
                1,
                entries().length()
            )
        }

    /**
     * The chain the row is about, asserted where a JVM can see it: the screen calls the bridge, the
     * bridge handler calls the repository, and the repository's answer path builds the part and starts
     * it. Delete any caller in that chain and this fails, which is the property "the plan is
     * reachable" really means.
     */
    @Test
    fun `the chain from the screen to the send entry exists`() {
        val screen = source("flutter_ui/lib/src/screens/recovery_plan_screen.dart")
        assertTrue(
            "the recovery screen must answer the plan through the bridge",
            screen.contains("bridge.answerRecoveryPlan(")
        )

        val activity = source("app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt")
        val branch = activity.indexOf("FlutterUiBridgeContract.METHOD_ANSWER_RECOVERY_PLAN ->")
        assertTrue("the bridge must handle the answer", branch >= 0)
        val handlerCall = activity.indexOf("repo.answerRecoveryPlan(", branch)
        assertTrue("the handler must call the repository's answer", handlerCall > branch)

        val repo = source("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt")
        val answer = repo.indexOf("suspend fun answerRecoveryPlan(")
        assertTrue("the repository must carry the answer", answer >= 0)
        val partPlan = repo.indexOf("partPlanFor(originalKey, plan)", answer)
        val start = repo.indexOf("startRecoveryPart(", answer)
        assertTrue("an approval must build the part", partPlan > answer)
        assertTrue("and start it", start > partPlan)
    }

    /** Gradle runs the unit tests with the module directory as the working directory. */
    private fun source(relative: String): String {
        val file = listOf(File(relative), File("../$relative")).firstOrNull { it.exists() }
        assertNotNull("guard must load $relative from ${File(".").absolutePath}", file)
        return file!!.readText()
    }
}
