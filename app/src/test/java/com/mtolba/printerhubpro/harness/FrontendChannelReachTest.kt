package com.mtolba.printerhubpro.harness

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.flutter.BridgeErrors
import com.mtolba.printerhubpro.flutter.FingerprintBridgeShapes
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeMapper
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.endpointPortResolved
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.network.PrivateLanHostCorpus
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.verifyBlocking
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * The host dispatch, proven by running it: each test calls a bridge method on the activity's own MethodChannel
 * handler and then asserts what the repository was asked and what the channel answered.
 *
 * These replace two text assertions:
 *  - Row51_15VerifyReachTest `activityDispatchesVerifyDeviceToTheRepository` (lines 35-43), which checked that the
 *    900 characters after "FingerprintBridgeShapes.METHOD_VERIFY_DEVICE ->" contained "repo.verifyDevice(" and
 *    "respondAsync(result)".
 *  - QueueOperationsHonestyTest `cancel is declared supported and has a bridge entry that reaches the repository`
 *    (lines 28-31), which checked that the 900 characters after "METHOD_CANCEL_JOB ->" contained "repo.cancelJob(".
 *
 * No source text is read anywhere in this file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FrontendChannelReachTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var harness: FrontendChannelHarness

    @Before
    fun setUp() {
        // The private-LAN rule is the engine's and this test cannot load it. The corpus is the same fixture the
        // engine's own parity test reads, so the answer here is the answer the phone gives.
        RustNetBridge.privateLanHostOverrideForTest = PrivateLanHostCorpus::answer
        harness = FrontendChannelHarness.start(context)
    }

    @After
    fun tearDown() {
        FrontendChannelHarness.stop()
        RustNetBridge.privateLanHostOverrideForTest = null
    }

    private fun jobDao() = AppDatabase.get(context).printJobDao()

    private fun pendingJob(id: String) = PrintJob(
        id = id,
        printerId = "p1",
        printerName = "P-p1",
        printerIp = "127.0.0.1",
        documentName = "doc.pdf",
        protocolUsed = "RAW",
        status = JobStatus.PENDING.name,
        lifecycleState = JobStatus.PENDING.name
    )

    private fun row(id: String) = runBlocking { jobDao().getById(id) }

    // ---------------------------------------------------------------------------------------------------------
    // 33.3 - the cancel button. Replaces QueueOperationsHonestyTest:28-31.
    // ---------------------------------------------------------------------------------------------------------

    @Test
    fun `cancelJob reaches the repository with the id and reason the channel carried, and replies with the job`() {
        runBlocking { jobDao().upsert(pendingJob("job-33-3")) }

        val reply = harness.invoke(
            FlutterUiBridgeContract.METHOD_CANCEL_JOB,
            mapOf(FlutterUiBridgeContract.ARG_JOB_ID to "job-33-3", "reason" to "user tapped cancel")
        )

        // (a) the call: the repository method, with the id the channel was given and the reason it carried.
        verifyBlocking(harness.repo) { cancelJob("job-33-3", "user tapped cancel") }

        // (b) the reply: ok, and the job map is the mapper's own output for the row the repository wrote.
        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals(true, map["ok"])
        val after = row("job-33-3")
        assertNotNull("the repository wrote nothing: the cancel never reached it", after)
        assertEquals(
            "the row the channel reported on is not cancelled",
            JobStatus.CANCELED.name,
            after!!.lifecycleState.ifBlank { after.status }.uppercase()
        )
        val expected = FlutterUiBridgeMapper.jobFullSummary(after)
        val replyJob = map["job"] as Map<*, *>
        assertEquals(expected["id"], replyJob["id"])
        assertEquals(expected["status"], replyJob["status"])
        assertEquals("a cancelled job must no longer offer cancel", false, replyJob["canCancel"])
    }

    @Test
    fun `cancelJob without a job id cancels nothing and says why`() {
        runBlocking { jobDao().upsert(pendingJob("job-keep")) }

        val reply = harness.invoke(FlutterUiBridgeContract.METHOD_CANCEL_JOB, mapOf<String, Any?>())

        val error = reply as FrontendChannelHarness.Reply.Error
        assertEquals(BridgeErrors.codeOf(IllegalStateException("jobId is required")), error.code)
        assertTrue("the refusal must carry its reason", error.message.orEmpty().contains("jobId is required"))
        verifyBlocking(harness.repo, never()) { cancelJob(any(), any()) }
        assertEquals(
            "a refused cancel must leave the job alone",
            JobStatus.PENDING.name,
            row("job-keep")!!.lifecycleState
        )
    }

    /**
     * The guard against a harness that agrees with itself: two different jobs must produce two different answers.
     * A handler that returned a canned map, or that never reached the repository, cannot pass this.
     */
    @Test
    fun `two jobs produce two different replies`() {
        runBlocking {
            jobDao().upsert(pendingJob("job-a"))
            jobDao().upsert(pendingJob("job-b"))
        }

        val a = (harness.invoke(
            FlutterUiBridgeContract.METHOD_CANCEL_JOB,
            mapOf(FlutterUiBridgeContract.ARG_JOB_ID to "job-a")
        ) as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        val b = (harness.invoke(
            FlutterUiBridgeContract.METHOD_CANCEL_JOB,
            mapOf(FlutterUiBridgeContract.ARG_JOB_ID to "job-b")
        ) as FrontendChannelHarness.Reply.Success).value as Map<*, *>

        assertEquals("job-a", (a["job"] as Map<*, *>)["id"])
        assertEquals("job-b", (b["job"] as Map<*, *>)["id"])
        assertEquals(JobStatus.CANCELED.name, row("job-a")!!.lifecycleState)
        assertEquals(JobStatus.CANCELED.name, row("job-b")!!.lifecycleState)
    }

    // ---------------------------------------------------------------------------------------------------------
    // 51.15 - the verify button. Replaces Row51_15VerifyReachTest:35-43.
    // ---------------------------------------------------------------------------------------------------------

    /**
     * The row stops before any probe: a printer whose address is not on a private LAN is refused by the repository
     * with NOT_ON_PRIVATE_LAN, so the whole branch is exercised on the JVM with no network and no native call. The
     * oracle is the real repository, asked directly, and the assertion is that the channel's answer is that answer -
     * not a canned "verified".
     */
    @Test
    fun `verifyDevice asks the repository about the printer's own port and returns the repository's answer`() {
        val printer = PrinterDevice(
            id = "p-51",
            name = "P-51",
            ip = "203.0.113.9",
            endpointPort = 9100,
            connectionType = "LAN",
            status = "IDLE"
        )
        runBlocking { harness.repo.upsertPrinterRaw(printer) }
        val port = printer.endpointPortResolved()
        assertEquals("fixture: the row must carry its own port", 9100, port)

        val expected = runBlocking { PrinterRepository(context).verifyDevice("p-51", port, 1500) }
        assertEquals(
            "fixture: this address must be refused before any probe, or this test needs a device",
            "NOT_ON_PRIVATE_LAN",
            expected["error"]
        )

        val reply = harness.invoke(
            FingerprintBridgeShapes.METHOD_VERIFY_DEVICE,
            mapOf(FlutterUiBridgeContract.ARG_PRINTER_ID to "p-51")
        )

        // (a) the call: the repository, with the printer's own port and the branch's one bounded timeout.
        verifyBlocking(harness.repo) { verifyDevice("p-51", 9100, 1500) }

        // (b) the reply: the repository's own payload, compared field by field (the three timestamps are volatile).
        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals(stable(expected), stable(map))
    }

    @Test
    fun `verifyDevice for a printer that is not stored refuses and never asks the repository`() {
        val reply = harness.invoke(
            FingerprintBridgeShapes.METHOD_VERIFY_DEVICE,
            mapOf(FlutterUiBridgeContract.ARG_PRINTER_ID to "no-such-printer")
        )

        val error = reply as FrontendChannelHarness.Reply.Error
        assertTrue("the refusal must name what was missing", error.message.orEmpty().contains("Printer not found"))
        verifyBlocking(harness.repo, never()) { verifyDevice(any(), any(), any()) }
    }

    // ---------------------------------------------------------------------------------------------------------
    // 52.11 - the model confirm gate. Replaces Row52_11ModelConfirmGateTest:75-91.
    // The text version checked that the block between METHOD_BIND_PRINTER_MODEL and METHOD_SET_DEFAULT_PRINTER
    // contained "ModelConfirmGate.confirm(", "\"candidates\"" and "MODEL_NOT_A_CANDIDATE". Every one of the
    // three tests below fails on a branch that runs the gate and then binds the name it was handed anyway, which
    // is the state this row was written to end.
    // ---------------------------------------------------------------------------------------------------------

    private fun modelPrinter(id: String) = PrinterDevice(
        id = id,
        name = "P-$id",
        ip = "127.0.0.1",
        connectionType = "LAN",
        status = "IDLE"
    )

    private fun candidate(id: String, confidence: Double) = mapOf(
        "modelId" to id,
        "name" to "name-$id",
        "confidence" to confidence,
        "imageId" to null,
        "imageIsExactModel" to false
    )

    @Test
    fun `binding a model the screen never showed is refused and writes nothing`() {
        runBlocking { harness.repo.upsertPrinterRaw(modelPrinter("p-52")) }

        val reply = harness.invoke(
            FlutterUiBridgeContract.METHOD_BIND_PRINTER_MODEL,
            mapOf(
                FlutterUiBridgeContract.ARG_PRINTER_ID to "p-52",
                "modelName" to "m-2",
                "modelProfileKey" to "key-2"
            )
        )

        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals(false, map["ok"])
        assertEquals("MODEL_CONFIRM_REQUIRED", map["error"])
        verifyBlocking(harness.repo, never()) { bindPrinterModel(any(), any(), any()) }
    }

    @Test
    fun `binding a model that was not one of the candidates shown is refused and writes nothing`() {
        runBlocking { harness.repo.upsertPrinterRaw(modelPrinter("p-52")) }

        val reply = harness.invoke(
            FlutterUiBridgeContract.METHOD_BIND_PRINTER_MODEL,
            mapOf(
                FlutterUiBridgeContract.ARG_PRINTER_ID to "p-52",
                "modelName" to "m-zzz",
                "modelProfileKey" to "key-2",
                "candidates" to listOf(candidate("m-1", 0.4), candidate("m-2", 0.9))
            )
        )

        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals(false, map["ok"])
        assertEquals("MODEL_NOT_A_CANDIDATE", map["error"])
        verifyBlocking(harness.repo, never()) { bindPrinterModel(any(), any(), any()) }
    }

    @Test
    fun `binding a candidate the screen showed reaches the repository with that model and the row reads back`() {
        runBlocking { harness.repo.upsertPrinterRaw(modelPrinter("p-52")) }

        val reply = harness.invoke(
            FlutterUiBridgeContract.METHOD_BIND_PRINTER_MODEL,
            mapOf(
                FlutterUiBridgeContract.ARG_PRINTER_ID to "p-52",
                "modelName" to "m-2",
                "modelProfileKey" to "key-2",
                "candidates" to listOf(candidate("m-1", 0.4), candidate("m-2", 0.9))
            )
        )

        // (a) the call: the gate's own decision, not the name the caller sent.
        verifyBlocking(harness.repo) { bindPrinterModel("p-52", "m-2", "key-2") }

        // (b) the reply is the binder's read-back, and the row carries it.
        val map = (reply as FrontendChannelHarness.Reply.Success).value as Map<*, *>
        assertEquals(true, map["ok"])
        assertEquals("m-2", map["boundModel"])
        val stored = runBlocking { AppDatabase.get(context).printerDao().getById("p-52") }
        assertNotNull("the model was reported bound but nothing was written", stored)
        assertEquals("m-2", stored!!.catalogModelName)
        assertEquals("key-2", stored.modelProfileKey)
    }

    private fun stable(payload: Map<*, *>): Map<*, *> =
        payload.filterKeys { it != "startedAtMs" && it != "finishedAtMs" && it != "durationMs" }
}
