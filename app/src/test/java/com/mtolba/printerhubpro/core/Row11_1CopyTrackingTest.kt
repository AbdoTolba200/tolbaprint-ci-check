package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.printing.JobCentre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

/** Rows 11.1 and 11.2: what happened to each copy of a job, and never more than the send loop saw. */
class Row11_1CopyTrackingTest {

    private fun trace() = "row11-1-" + UUID.randomUUID()

    private fun job(t: String, copies: Int) = PrintJob(
        id = "row-$t", printerName = "HP", printerIp = "192.168.1.10",
        documentName = "doc.pdf", protocolUsed = "RAW", traceId = t, copies = copies, pageCount = 2
    )

    @Test
    fun `a job nobody tracked says not recorded once and invents no copy`() {
        val t = trace()
        assertNull(JobTrackingEngine.copyProgress(t))
        val lines = JobCentre.copyDetails(job(t, 3), null)
        assertEquals(1, lines.size)
        assertFalse(lines[0].recorded)
        assertEquals(JobCentre.NOT_RECORDED, lines[0].value)
    }

    @Test
    fun `each copy is tracked on its own and a clean push is handed off, never printed`() {
        val t = trace()
        JobTrackingEngine.copyPush(t, 1, 3) { }
        JobTrackingEngine.copyPush(t, 2, 3) { }
        val p = JobTrackingEngine.copyProgress(t)!!
        assertEquals(3, p.total)
        assertEquals(2, p.handedOff)
        assertEquals(
            listOf(JobTrackingEngine.CopyState.HANDED_OFF, JobTrackingEngine.CopyState.HANDED_OFF, JobTrackingEngine.CopyState.PENDING),
            p.states
        )
        val j = JobTrackingEngine.apply(job(t, 3), JobTrackingEngine.markTransportAccepted(t, 50, "sent"))
        val lines = JobCentre.copyDetails(j, p)
        assertEquals(3, lines.size)
        assertEquals("النسخة 1 من 3", lines[0].label)
        assertTrue(lines[0].value.contains("غير مؤكدة"))
        assertEquals("بانتظار الإرسال", lines[2].value)
        assertTrue(lines.all { it.recorded })
    }

    @Test
    fun `a failing copy is marked failed, the error is rethrown and later copies stay unsent`() {
        val t = trace()
        JobTrackingEngine.copyPush(t, 1, 3) { }
        try {
            JobTrackingEngine.copyPush(t, 2, 3) { throw IllegalStateException("boom") }
            fail("the error must be rethrown")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        val p = JobTrackingEngine.copyProgress(t)!!
        assertEquals(JobTrackingEngine.CopyState.FAILED, p.states[1])
        assertEquals(JobTrackingEngine.CopyState.PENDING, p.states[2])
        val j = JobTrackingEngine.apply(job(t, 3), JobTrackingEngine.markFailed(t, "boom"))
        val lines = JobCentre.copyDetails(j, p)
        assertEquals("فشل إرسال هذه النسخة", lines[1].value)
        assertEquals("لم تُرسل", lines[2].value)
    }

    @Test
    fun `an uncertain outcome is kept apart from a failure`() {
        val t = trace()
        try {
            JobTrackingEngine.copyPush(t, 1, 2, { it.message == "uncertain" }) { throw IllegalStateException("uncertain") }
            fail("the error must be rethrown")
        } catch (e: IllegalStateException) {
        }
        assertEquals(JobTrackingEngine.CopyState.UNCERTAIN, JobTrackingEngine.copyProgress(t)!!.states[0])
    }

    @Test
    fun `an impossible copy index records nothing and clearing the snapshot clears the copies`() {
        val t = trace()
        assertNull(JobTrackingEngine.markCopy(t, 0, 3, JobTrackingEngine.CopyState.SENDING))
        assertNull(JobTrackingEngine.markCopy(t, 4, 3, JobTrackingEngine.CopyState.SENDING))
        assertNull(JobTrackingEngine.markCopy("", 1, 3, JobTrackingEngine.CopyState.SENDING))
        assertNull(JobTrackingEngine.copyProgress(t))
        JobTrackingEngine.copyPush(t, 1, 1) { }
        JobTrackingEngine.clearSnapshot(t)
        assertNull(JobTrackingEngine.copyProgress(t))
    }
}
