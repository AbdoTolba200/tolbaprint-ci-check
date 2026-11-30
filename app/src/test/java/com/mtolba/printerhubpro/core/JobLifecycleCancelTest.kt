package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.printing.PrintJobCanceledSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mandatory reliability tests (C + D): cancel flow and truthful state model.
 *
 *  - C: a cancel accepted locally must stop any further page data for that job —
 *    send loops call [JobTrackingEngine.throwIfCancelRequested] before every
 *    copy/chunk push, which throws [PrintJobCanceledSignal].
 *  - C: the lifecycle transition is CancelRequested -> Cancelled.
 *  - D: transport acceptance never displays as printed (stays SUBMITTED); completion
 *    only ever carries printer evidence (source PRINTER) or is explicitly flagged as
 *    an estimate (truthfulEstimate=true); unknown outcomes stay non-terminal.
 */
class JobLifecycleCancelTest {

    private fun job(traceId: String = "trace-1") = PrintJob(
        id = "row-1",
        printerName = "HP",
        printerIp = "192.168.1.10",
        documentName = "doc.pdf",
        protocolUsed = "IPP",
        traceId = traceId
    )

    // ---- Mandatory 3: cancel ----

    @Test
    fun `cancel accepted locally makes every later data push throw before writing`() {
        val traceId = "cancel-inflight"
        assertTrue(JobTrackingEngine.requestCancel(traceId))
        assertFalse(JobTrackingEngine.requestCancel(traceId))

        val thrown = assertThrows(PrintJobCanceledSignal::class.java) {
            JobTrackingEngine.throwIfCancelRequested(traceId, "stop before next copy")
        }
        assertTrue(thrown.message.orEmpty().contains("stop before next copy"))

        JobTrackingEngine.clearCancelRequest(traceId)
        // After the clear (new submission with a fresh trace id) pushes are allowed.
        JobTrackingEngine.throwIfCancelRequested(traceId, "should not throw")
    }

    @Test
    fun `cancel signal is scoped per trace id`() {
        JobTrackingEngine.requestCancel("job-A")
        assertThrows(PrintJobCanceledSignal::class.java) {
            JobTrackingEngine.throwIfCancelRequested("job-A")
        }
        JobTrackingEngine.throwIfCancelRequested("job-B")
        JobTrackingEngine.clearCancelRequest("job-A")
    }

    @Test
    fun `lifecycle transition is CancelRequested then Cancelled`() {
        val traceId = "cancel-transition"
        val requested = JobTrackingEngine.markCancelRequested(traceId, "تم قبول طلب الإلغاء")
        assertEquals(JobStatus.CANCELED, requested.state)
        assertEquals(JobTrackingEngine.SOURCE_CANCEL_REQUESTED, requested.statusSource)

        val confirmed = JobTrackingEngine.markCanceled(traceId, "أُلغيت المهمة محليًا")
        assertEquals(JobStatus.CANCELED, confirmed.state)
        assertEquals(JobTrackingEngine.SOURCE_USER, confirmed.statusSource)
        assertEquals("The cancel flow ends in the Cancelled state", JobStatus.CANCELED, confirmed.state)
        assertNotEquals(requested.statusSource, confirmed.statusSource)
    }

    @Test
    fun `cancel events map to truthful job rows`() {
        val event = JobTrackingEngine.markCanceled("row-truth", "cancelled")
        val updated = JobTrackingEngine.apply(job("row-truth"), event)
        assertEquals(JobStatus.CANCELED.name, updated.lifecycleState)
        assertEquals(JobStatus.CANCELED.name, updated.status)
        assertFalse(updated.truthfulEstimate)
        assertEquals(JobTrackingEngine.SOURCE_USER, updated.statusSource)
        assertTrue(updated.completedAt > 0)
    }

    // ---- Mandatory 4: truthful state model ----

    @Test
    fun `transport accepted never displays as printed`() {
        val event = JobTrackingEngine.markTransportAccepted("t1", 70, "transport acked")
        assertEquals("Transport Accepted stays SUBMITTED — never completed/printed", JobStatus.SUBMITTED, event.state)
        assertEquals(JobTrackingEngine.SOURCE_TRANSPORT_ACCEPTED, event.statusSource)
        val applied = JobTrackingEngine.apply(job("t1"), event)
        assertEquals(JobStatus.SUBMITTED.name, applied.lifecycleState)
        assertEquals("canCancel stays true for submitted jobs", JobStatus.SUBMITTED.name, applied.status)
    }

    @Test
    fun `printer accepted is verifiable but is not completion`() {
        val event = JobTrackingEngine.markPrinterAccepted("t2", message = "job-id=42 accepted")
        assertEquals(JobStatus.SUBMITTED, event.state)
        assertEquals(JobTrackingEngine.SOURCE_PRINTER_ACCEPTED, event.statusSource)
        assertFalse(event.truthfulEstimate)
    }

    @Test
    fun `preparing and rendering are client-side facts`() {
        val preparing = JobTrackingEngine.markPreparing("t3", message = "preparing payload")
        assertEquals(JobStatus.SPOOLING, preparing.state)
        assertEquals(JobTrackingEngine.SOURCE_CLIENT, preparing.statusSource)
        assertFalse(preparing.truthfulEstimate)

        val rendering = JobTrackingEngine.markRendering("t3b", message = "materializing pages")
        assertEquals(JobStatus.SPOOLING, rendering.state)
        assertEquals(JobTrackingEngine.SOURCE_CLIENT, rendering.statusSource)
    }

    @Test
    fun `transport delivery without printer evidence stays unknown`() {
        // Every engine path that produces COMPLETED obeys the evidence rule:
        //  - direct printer report: truthfulEstimate=false, source=PRINTER
        //  - purged=>completed inference: truthfulEstimate=true, source=PRINTER_INFERENCE
        val direct = JobTrackingEngine.markCompleted("c1", "IPP job-state=completed")
        assertEquals(false, direct.truthfulEstimate)
        assertEquals(JobTrackingEngine.SOURCE_PRINTER, direct.statusSource)

        val inferred = JobTrackingEngine.markCompletedByInference("c2", message = "purged by printer")
        assertTrue(inferred.truthfulEstimate)
        assertEquals(JobTrackingEngine.SOURCE_PRINTER_INFERENCE, inferred.statusSource)

        val delivered = JobTrackingEngine.markTransportDeliveredEstimate("c3", "raw transport delivered")
        assertTrue("Transport delivery without printer evidence MUST be an estimate", delivered.truthfulEstimate)
        assertEquals(JobTrackingEngine.SOURCE_TRANSPORT_DELIVERED, delivered.statusSource)
        assertEquals(JobStatus.UNKNOWN, delivered.state)
        val applied = JobTrackingEngine.apply(job("c3"), delivered)
        assertEquals(JobStatus.UNKNOWN.name, applied.status)
        assertEquals(0L, applied.completedAt)
    }

    @Test
    fun `unknown outcomes stay non-terminal and estimated`() {
        val event = JobTrackingEngine.markStatusUnavailable("u1", "uncertain send outcome")
        assertEquals(JobStatus.UNKNOWN, event.state)
        assertTrue(event.truthfulEstimate)
        assertEquals(JobTrackingEngine.SOURCE_UNKNOWN, event.statusSource)
        val applied = JobTrackingEngine.apply(job("u1"), event)
        assertEquals(JobStatus.UNKNOWN.name, applied.lifecycleState)
        assertEquals("Unknown rows never claim completion", 0L, applied.completedAt)
    }

    @Test
    fun `estimates are always flagged`() {
        val estimatedSubmission = JobTrackingEngine.markEstimatedSubmitted("e1", "time-based estimate")
        assertTrue(estimatedSubmission.truthfulEstimate)
        assertEquals(JobTrackingEngine.SOURCE_ESTIMATED, estimatedSubmission.statusSource)
        assertEquals(JobStatus.SUBMITTED, estimatedSubmission.state)

        val estimatedPrinting = JobTrackingEngine.markPrinting("e2", 80, truthfulEstimate = true, message = "estimated")
        assertTrue(estimatedPrinting.truthfulEstimate)
        assertEquals(JobTrackingEngine.SOURCE_ESTIMATED, estimatedPrinting.statusSource)

        val evidencePrinting = JobTrackingEngine.markPrinting("e3", 80, truthfulEstimate = false, message = "printer reported")
        assertFalse(evidencePrinting.truthfulEstimate)
        assertEquals(JobTrackingEngine.SOURCE_PRINTER, evidencePrinting.statusSource)
    }

    @Test
    fun `ipp lifecycle preserves the flutter status vocabulary`() {
        // Existing display values are preserved: queued/submitted/processing/printing/
        // completed/failed/cancelled come from these JobStatus names.
        assertEquals(JobStatus.QUEUED.name, JobTrackingEngine.markQueued("v1").state.name)
        assertEquals(JobStatus.SUBMITTED.name, JobTrackingEngine.markSubmitted("v2").state.name)
        assertEquals(JobStatus.SPOOLING.name, JobTrackingEngine.markSpooling("v3", 10, true, "x").state.name)
        assertEquals(JobStatus.PRINTING.name, JobTrackingEngine.markPrinting("v4", 50, true, "x").state.name)
        assertEquals(JobStatus.COMPLETED.name, JobTrackingEngine.markCompleted("v5", "x").state.name)
        assertEquals(JobStatus.FAILED.name, JobTrackingEngine.markFailed("v6", "x").state.name)
        assertEquals(JobStatus.CANCELED.name, JobTrackingEngine.markCanceled("v7", "x").state.name)
        assertNull(JobTrackingEngine.snapshot("never-used"))
    }

    @Test
    fun `apply keeps lifecycle rows consistent`() {
        val accepted = JobTrackingEngine.apply(job("a1"), JobTrackingEngine.markTransportAccepted("a1", 60, "ok"))
        assertEquals(JobStatus.SUBMITTED.name, accepted.lifecycleState)
        assertEquals(0L, accepted.completedAt)
        assertTrue(accepted.submittedAt > 0)

        val completed = JobTrackingEngine.apply(accepted, JobTrackingEngine.markCompleted("a1", "done"))
        assertEquals(JobStatus.COMPLETED.name, completed.lifecycleState)
        assertEquals(JobStatus.SUCCESS.name, completed.status)
        assertTrue(completed.completedAt > 0)
        assertFalse(completed.truthfulEstimate)
    }
}
