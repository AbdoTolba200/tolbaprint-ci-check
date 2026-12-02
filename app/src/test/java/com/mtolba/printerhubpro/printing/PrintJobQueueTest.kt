package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintJobQueueTest {
    private var now = 1_000L
    // The clock is the first parameter and the scheduler is the second, so a trailing lambda would
    // bind to the scheduler. Name the argument.
    private fun q() = PrintJobQueue(clock = { now })

    @Test fun fifoWithinSamePriority() {
        val q = q(); q.enqueue("a", "p"); q.enqueue("b", "p")
        assertEquals("a", q.takeNext("p")!!.id)
    }

    @Test fun higherPriorityJumpsTheLine() {
        val q = q(); q.enqueue("a", "p"); q.enqueue("b", "p", JobPriority.HIGH); q.enqueue("c", "p", JobPriority.LOW)
        assertEquals("b", q.takeNext("p")!!.id)
    }

    @Test fun onlyOneRunningPerPrinterButPrintersAreIndependent() {
        val q = q(); q.enqueue("a", "p1"); q.enqueue("b", "p1"); q.enqueue("c", "p2")
        assertEquals("a", q.takeNext("p1")!!.id)
        assertNull(q.takeNext("p1"))
        assertEquals("c", q.takeNext("p2")!!.id)
        assertTrue(q.complete("a"))
        assertEquals("b", q.takeNext("p1")!!.id)
    }

    @Test fun scheduledJobWaitsForItsTime() {
        val q = q(); q.enqueue("later", "p", notBeforeMs = 5_000)
        assertNull(q.takeNext("p"))
        assertEquals(5_000L, q.nextDueAt("p"))
        now = 5_000
        assertEquals("later", q.takeNext("p")!!.id)
    }

    @Test fun scheduledJobDoesNotBlockDueJob() {
        val q = q(); q.enqueue("later", "p", JobPriority.HIGH, 9_000); q.enqueue("now", "p")
        assertEquals("now", q.takeNext("p")!!.id)
    }

    @Test fun pausedPrinterAndPausedJobAreSkipped() {
        val q = q(); q.enqueue("a", "p"); q.enqueue("b", "p")
        q.pausePrinter("p"); assertNull(q.takeNext("p")); q.resumePrinter("p")
        assertTrue(q.pauseJob("a"))
        assertEquals("b", q.takeNext("p")!!.id)
        q.complete("b")
        assertNull(q.takeNext("p"))
        assertTrue(q.resumeJob("a"))
        assertEquals("a", q.takeNext("p")!!.id)
    }

    @Test fun cancelWorksOnWaitingJobsButNotOnRunning() {
        val q = q(); q.enqueue("a", "p"); q.enqueue("b", "p")
        q.takeNext("p")
        assertFalse(q.cancel("a"))           // already on the wire
        assertTrue(q.cancel("b"))
        q.complete("a")
        assertNull(q.takeNext("p"))
    }

    @Test fun enqueueIsIdempotentAndRejectsBlankIds() {
        val q = q()
        assertTrue(q.enqueue("a", "p")); assertFalse(q.enqueue("a", "p"))
        assertFalse(q.enqueue("", "p")); assertFalse(q.enqueue("x", ""))
    }

    @Test fun failedJobFreesThePrinterAndPurgeDropsFinished() {
        val q = q(); q.enqueue("a", "p"); q.enqueue("b", "p")
        q.takeNext("p"); assertTrue(q.fail("a"))
        assertEquals("b", q.takeNext("p")!!.id)
        assertEquals(1, q.purgeFinished())
        assertNull(q.get("a"))
    }

    @Test fun finishRequiresRunningState() {
        val q = q(); q.enqueue("a", "p")
        assertFalse(q.complete("a"))
    }
}
