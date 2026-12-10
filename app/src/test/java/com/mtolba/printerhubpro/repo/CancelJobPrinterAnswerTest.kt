package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.printing.PrintJobCanceledSignal
import kotlinx.coroutines.runBlocking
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
 * Row 33.3, cancelJob end to end with the native IPP call replaced through PrinterRepository.ippCancelCall.
 *
 * 1. a job already in a terminal state is refused and nothing is sent to the printer;
 * 2. the local cancel signal is accepted BEFORE the printer is asked (the fake checks it at call time), so no
 *    further page data can be pushed for that job;
 * 3. the printer's own answer decides the reported outcome: a refusal never reads as "cancelled on the printer",
 *    and the tracking entry survives so a later poll can reconcile; a confirmation does say so and drops the entry.
 *
 * Mutations: report success from the local state instead of the printer result and test 3 fails; call the printer
 * before requestCancel and test 2 fails; drop the terminal-state guard and test 1 fails.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CancelJobPrinterAnswerTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val traces = mutableListOf<String>()

    @After
    fun clearSignals() {
        traces.forEach { JobTrackingEngine.clearCancelRequest(it) }
    }

    private fun printerResult(ok: Boolean, jobId: Int) = RustNetBridge.IppOperationResult(
        ok = ok, operation = "Cancel-Job", traceRequestId = "t", classification = if (ok) "ok" else "printer_refused",
        reason = "", scheme = "ipp", host = "192.0.2.10", port = 631, path = "/ipp/print",
        endpointUrl = "ipp://192.0.2.10:631/ipp/print", printerUri = "ipp://192.0.2.10:631/ipp/print",
        serviceType = "ipp", protocolHint = "ipp", httpStatus = 200, ippStatusCode = if (ok) 0 else 0x0400,
        ippStatusText = "", requestId = 1, tcpReachable = true, httpPostCount = 1,
        requestHasCopies = false, requestHasMediaSource = false, requestHasSides = false,
        requestHasPrintColorMode = false, requestHasPrintQuality = false, requestHasPrintScaling = false,
        requestHasPageRanges = false, requestedCopies = 1, copiesSupportedReported = false,
        copiesSupportedValues = "", attributes = emptyList(), jobId = jobId, error = ""
    )

    private fun seedJob(id: String, trace: String, state: JobStatus): PrintJob {
        traces += trace
        val job = PrintJob(
            id = id, printerName = "P", printerIp = "192.0.2.10", documentName = "d.pdf", protocolUsed = "IPP",
            status = state.name, lifecycleState = state.name, traceId = trace
        )
        runBlocking { AppDatabase.get(context).printJobDao().upsert(job) }
        return job
    }

    /** The tracking map and its writer are private; the test seeds and reads them by reflection, nothing else. */
    private fun track(repo: PrinterRepository, trace: String, printerJobId: Int) {
        val cfgClass = Class.forName("com.mtolba.printerhubpro.repo.PrinterRepository\$IppEndpointConfig")
        val cfg = cfgClass.declaredConstructors.single().apply { isAccessible = true }
            .newInstance("192.0.2.10", "192.0.2.10", 631, "/ipp/print", "ipp", "ipp")
        val m = PrinterRepository::class.java.declaredMethods.single {
            it.name == "rememberIppJobTracking" && it.parameterCount == 8 && !it.isSynthetic
        }.apply { isAccessible = true }
        m.invoke(repo, trace, printerJobId, cfg, "192.0.2.10", false, 1, 1, "")
    }

    private fun isTracked(repo: PrinterRepository, trace: String): Boolean {
        val f = PrinterRepository::class.java.getDeclaredField("ippJobTrackingByTrace").apply { isAccessible = true }
        return (f.get(repo) as Map<*, *>).containsKey(trace)
    }

    @Test
    fun `a terminal job is refused and the printer is never asked`() {
        val repo = PrinterRepository(context)
        val job = seedJob("c1", "TRACE-C1", JobStatus.COMPLETED)
        var asked = false
        repo.ippCancelCall = { _, _, _, _, _ -> asked = true; printerResult(true, 7) }

        val r = runBlocking { repo.cancelJob(job.id) }

        assertTrue(r.isFailure)
        assertFalse(asked)
    }

    @Test
    fun `the local cancel signal is accepted before the printer is asked`() {
        val repo = PrinterRepository(context)
        val job = seedJob("c2", "TRACE-C2", JobStatus.SUBMITTED)
        track(repo, job.traceId, 7)
        var signalWasUpAtCallTime = false
        repo.ippCancelCall = { _, _, _, _, _ ->
            signalWasUpAtCallTime = runCatching {
                JobTrackingEngine.throwIfCancelRequested(job.traceId, "probe")
            }.exceptionOrNull() is PrintJobCanceledSignal
            printerResult(true, 7)
        }

        runBlocking { repo.cancelJob(job.id) }

        assertTrue("the printer was asked before the local cancel was accepted", signalWasUpAtCallTime)
    }

    @Test
    fun `a printer that refuses is not reported as stopped and its tracking entry survives`() {
        val repo = PrinterRepository(context)
        val job = seedJob("c3", "TRACE-C3", JobStatus.SUBMITTED)
        track(repo, job.traceId, 7)
        repo.ippCancelCall = { _, _, _, _, _ -> printerResult(false, 7) }

        val updated = runBlocking { repo.cancelJob(job.id) }.getOrThrow()

        assertFalse("claims the printer cancelled it", updated.message.contains("على الطابعة"))
        // The whole sentence, not a fragment of it: this test pins the words a person reads for a
        // printer that was asked and did not confirm, so a fragment would let the sentence change
        // around it. JobCancelMessages.kt, the isIpp && cancelAttempted branch.
        assertTrue(
            "the sentence for an IPP cancel the printer did not confirm",
            updated.message.contains(
                "أُلغيت المهمة محليًا فقط؛ لم تؤكد الطابعة الإلغاء (قد تستمر الطباعة)."
            )
        )
        assertTrue("a failed cancel left nothing for a later poll to reconcile", isTracked(repo, job.traceId))
        assertEquals(JobStatus.CANCELED.name, updated.status)
    }

    @Test
    fun `a printer that confirms is reported as stopped and the entry is dropped`() {
        val repo = PrinterRepository(context)
        val job = seedJob("c4", "TRACE-C4", JobStatus.SUBMITTED)
        track(repo, job.traceId, 7)
        repo.ippCancelCall = { _, _, _, _, _ -> printerResult(true, 7) }

        val updated = runBlocking { repo.cancelJob(job.id) }.getOrThrow()

        assertTrue(updated.message.contains("على الطابعة"))
        assertTrue(updated.message.contains("7"))
        assertFalse(isTracked(repo, job.traceId))
        assertNotNull(updated)
    }
}
