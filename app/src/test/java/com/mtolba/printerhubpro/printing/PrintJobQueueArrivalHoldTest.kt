package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 50.37: a release for an arrival hold must only ever release that hold's own job state. The
 * exact-reason calls refuse a job some other control held, so an arrival release cannot lift a hold the
 * user placed by hand.
 */
class PrintJobQueueArrivalHoldTest {

    private fun held(reason: String): PrintJobQueue {
        val q = PrintJobQueue(clock = { 1_000L })
        assertTrue(q.enqueue("j1", "p1"))
        assertTrue(q.holdJob("j1", reason))
        return q
    }

    @Test
    fun `held for the exact reason only`() {
        val q = held("until Office")
        assertTrue(q.isJobHeldFor("j1", "until Office"))
        assertFalse(q.isJobHeldFor("j1", "another reason"))
        assertFalse(q.isJobHeldFor("missing", "until Office"))
    }

    @Test
    fun `a release with the wrong reason leaves the job held`() {
        val q = held("until Office")
        assertFalse(q.releaseJobHeldFor("j1", "another reason"))
        assertEquals(QueuedJobState.PAUSED, q.snapshot().first().state)
        assertNull("a held job must not start", q.takeNext("p1"))
    }

    @Test
    fun `a release with the right reason lets the job start`() {
        val q = held("until Office")
        assertTrue(q.releaseJobHeldFor("j1", "until Office"))
        assertEquals(QueuedJobState.QUEUED, q.snapshot().first().state)
        assertEquals("j1", q.takeNext("p1")?.id)
    }

    @Test
    fun `a job that is not paused is not held for anyone`() {
        val q = PrintJobQueue(clock = { 1_000L })
        assertTrue(q.enqueue("j1", "p1"))
        assertFalse(q.isJobHeldFor("j1", "until Office"))
        assertFalse(q.releaseJobHeldFor("j1", "until Office"))
    }

    @Test
    fun `replacing the line keeps the job held and never touches another hold`() {
        val q = held("until Office")
        assertFalse(q.replaceHoldReason("j1", "another reason", "new line"))
        assertEquals("until Office", q.jobHoldReason("j1"))
        assertFalse(q.replaceHoldReason("j1", "until Office", "  "))
        assertTrue(q.replaceHoldReason("j1", "until Office", "new line"))
        assertEquals("new line", q.jobHoldReason("j1"))
        assertEquals(QueuedJobState.PAUSED, q.snapshot().first().state)
        assertNull("still held, never started by the new line", q.takeNext("p1"))
    }
}
