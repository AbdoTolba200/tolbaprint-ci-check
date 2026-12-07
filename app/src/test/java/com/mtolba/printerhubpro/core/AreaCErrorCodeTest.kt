package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/** Row 11.2 structured error code. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class AreaCErrorCodeTest {
    private fun job(t: String) = PrintJob(id = "e1", printerName = "HP", printerIp = "1.1.1.1", documentName = "d.pdf", protocolUsed = "IPP", traceId = t)

    @Test
    fun `a failure with a code stores the code and keeps the readable text`() {
        val t = "area-c-err-" + UUID.randomUUID()
        val j = JobTrackingEngine.apply(job(t), JobTrackingEngine.markFailed(t, "printer refused the job", "client-error-document-format-not-supported"))
        assertEquals("client-error-document-format-not-supported", j.errorCode)
        assertEquals("printer refused the job", j.message)
        assertEquals("FAILED", j.status)
        JobTrackingEngine.clearSnapshot(t)
    }

    @Test
    fun `a failure without a code leaves it null and a blank code counts as none`() {
        val t = "area-c-err2-" + UUID.randomUUID()
        assertNull(JobTrackingEngine.apply(job(t), JobTrackingEngine.markFailed(t, "connection refused")).errorCode)
        assertNull(JobTrackingEngine.apply(job(t), JobTrackingEngine.markFailed(t, "x", "  ")).errorCode)
        JobTrackingEngine.clearSnapshot(t)
    }

    @Test
    fun `a later non-failure event keeps the code and a new failure without one clears it`() {
        val t = "area-c-err3-" + UUID.randomUUID()
        var j = JobTrackingEngine.apply(job(t), JobTrackingEngine.markFailed(t, "failed", "E1"))
        j = JobTrackingEngine.apply(j, JobTrackingEngine.markQueued(t, "retry queued"))
        assertEquals("E1", j.errorCode)
        j = JobTrackingEngine.apply(j, JobTrackingEngine.markFailed(t, "failed again"))
        assertNull(j.errorCode)
        JobTrackingEngine.clearSnapshot(t)
    }
}
