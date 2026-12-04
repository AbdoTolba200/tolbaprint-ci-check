package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Area C, rows 11.2 (state, source, result, error fields) and 37.8. Written against the real
 * signatures; not compiled or run by the author.
 */
class AreaCJobTrackingRowsTest {

    private fun trace() = "area-c-" + UUID.randomUUID()

    private fun job(traceId: String) = PrintJob(
        id = "row-" + traceId, printerName = "HP", printerIp = "192.168.1.10",
        documentName = "doc.pdf", protocolUsed = "IPP", traceId = traceId, copies = 3, pageCount = 7
    )

    @Test
    fun `row 37-8 submission and acceptance are never completion, only printer evidence completes`() {
        val t = trace()
        var j = job(t)
        j = JobTrackingEngine.apply(j, JobTrackingEngine.markQueued(t))
        assertEquals("QUEUED", j.lifecycleState)
        j = JobTrackingEngine.apply(j, JobTrackingEngine.markSubmitted(t))
        assertEquals(JobTrackingEngine.SOURCE_TRANSPORT_SENDING, j.statusSource)
        j = JobTrackingEngine.apply(j, JobTrackingEngine.markTransportAccepted(t, 40, "accepted"))
        assertEquals("SUBMITTED", j.status)
        assertEquals(JobTrackingEngine.SOURCE_TRANSPORT_ACCEPTED, j.statusSource)
        j = JobTrackingEngine.apply(j, JobTrackingEngine.markPrinterAccepted(t, 10, "job-id returned"))
        assertEquals("SUBMITTED", j.status)
        assertEquals(JobTrackingEngine.SOURCE_PRINTER_ACCEPTED, j.statusSource)
        assertEquals(0L, j.completedAt)
        assertTrue(j.submittedAt > 0L)
        j = JobTrackingEngine.apply(j, JobTrackingEngine.markCompleted(t, "printer says completed"))
        assertEquals(JobStatus.SUCCESS.name, j.status)
        assertEquals("COMPLETED", j.lifecycleState)
        assertEquals(JobTrackingEngine.SOURCE_PRINTER, j.statusSource)
        assertEquals(100, j.progressPercent)
        assertFalse(j.truthfulEstimate)
        assertTrue(j.completedAt > 0L)
        JobTrackingEngine.clearSnapshot(t)
    }

    @Test
    fun `row 11-2 a delivery with no printer evidence stays unknown, with no completed pages or time`() {
        val t = trace()
        val j = JobTrackingEngine.apply(job(t), JobTrackingEngine.markTransportDeliveredEstimate(t, "socket written"))
        assertEquals("UNKNOWN", j.status)
        assertEquals(-1, j.progressPercent)
        assertTrue(j.truthfulEstimate)
        assertEquals(0L, j.completedAt)
        assertEquals("socket written", j.message)
        val inferred = JobTrackingEngine.markCompletedByInference(t, message = "purged from printer queue")
        assertTrue(inferred.truthfulEstimate)
        assertEquals(JobTrackingEngine.SOURCE_PRINTER_INFERENCE, inferred.statusSource)
        JobTrackingEngine.clearSnapshot(t)
    }

    @Test
    fun `row 11-2 failure and cancel keep their error text, source and finish time`() {
        val t = trace()
        val failed = JobTrackingEngine.apply(job(t), JobTrackingEngine.markFailed(t, "connection refused"))
        assertEquals("FAILED", failed.status)
        assertEquals("connection refused", failed.message)
        assertTrue(failed.completedAt > 0L)
        val c = trace()
        assertTrue(JobTrackingEngine.requestCancel(c))
        assertFalse(JobTrackingEngine.requestCancel(c))
        val requested = JobTrackingEngine.markCancelRequested(c, "cancel accepted")
        assertEquals(JobTrackingEngine.SOURCE_CANCEL_REQUESTED, requested.statusSource)
        val done = JobTrackingEngine.markCanceled(c, "cancelled")
        assertEquals(JobTrackingEngine.SOURCE_USER, done.statusSource)
        assertEquals(done, JobTrackingEngine.snapshot(c))
        JobTrackingEngine.clearCancelRequest(c)
        JobTrackingEngine.clearSnapshot(c)
        JobTrackingEngine.clearSnapshot(t)
        assertNull(JobTrackingEngine.snapshot(t))
        assertNotNull(done)
    }
}
