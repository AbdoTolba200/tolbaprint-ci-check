package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 29/33: an entry the sender has given up on must leave the queue, whether or not anything ever
 * started it.
 *
 * The bug this pins: the send path creates the queue entry at the waiting point, before the lane, and
 * then closes it from a catch. complete() and fail() move a RUNNING entry only, so an entry that
 * never started - a job cancelled while waiting its turn, or a submission that threw before anything
 * took it - stayed QUEUED for the life of the process. It counted in waitingCount for ever, and the
 * next takeNext for that printer started it, which left a RUNNING entry with no sender and stopped
 * that printer's queue of record from advancing again.
 *
 * Pure queue: no coroutines, no threads, no clock of its own. The scheduler-level cancellation is not
 * reproduced here; what a cancellation leaves behind is a QUEUED entry, and that is the case below.
 */
class PrintJobQueueCloseTest {

    private fun newQueue() = PrintJobQueue(clock = { 1_000L })

    @Test
    fun closeOnAQueuedEntryMarksItFailedAndStopsItCountingAsWaiting() {
        val queue = newQueue()
        queue.enqueue("a1", "printer-a")
        queue.enqueue("a2", "printer-a")

        assertTrue("a queued entry can be closed", queue.close("a1", QueuedJobState.FAILED))

        assertEquals(QueuedJobState.FAILED, queue.get("a1")?.state)
        assertEquals("only a2 is still waiting", 1, queue.waitingCount("printer-a"))
        assertEquals("and the closed entry can be purged like any other finished one", 1, queue.purgeFinished())
        assertNull("nothing is left of a1", queue.get("a1"))
    }

    @Test
    fun theCancelWhileWaitingSequenceLeavesNothingWaitingForThatPrinter() {
        // The send path's order: enqueue at the waiting point, then the lane is cancelled before
        // anything takes the job. close() is what the guard now calls in that case.
        val queue = newQueue()
        queue.enqueue("key", "printer-a")

        assertTrue(queue.close("key", QueuedJobState.FAILED))

        assertEquals("a cancelled job is not still waiting", 0, queue.waitingCount("printer-a"))
        assertNull("and nothing can start it afterwards", queue.takeNext("printer-a"))
    }

    @Test
    fun aClosedQueuedEntryNeverStartsAndTheNextJobDoes() {
        val queue = newQueue()
        queue.enqueue("a1", "printer-a")
        queue.enqueue("a2", "printer-a")
        queue.close("a1", QueuedJobState.FAILED)

        val started = queue.takeNext("printer-a")

        assertNotNull("the printer still has a job to start", started)
        assertEquals("and it is the one that was never closed", "a2", started?.id)
    }

    @Test
    fun closeOnARunningEntryStillClosesIt() {
        val queue = newQueue()
        queue.enqueue("a1", "printer-a")
        queue.enqueue("a2", "printer-a")
        assertNotNull(queue.takeNext("printer-a"))

        assertTrue(queue.close("a1", QueuedJobState.DONE))

        assertEquals(QueuedJobState.DONE, queue.get("a1")?.state)
        assertEquals("the printer can start the next job", "a2", queue.takeNext("printer-a")?.id)
    }

    @Test
    fun closeLeavesAFinishedEntryAlone() {
        val queue = newQueue()
        queue.enqueue("a1", "printer-a")
        queue.takeNext("printer-a")
        assertTrue(queue.complete("a1"))

        assertFalse("closing a finished entry must not reopen it", queue.close("a1", QueuedJobState.FAILED))
        assertEquals(QueuedJobState.DONE, queue.get("a1")?.state)
    }

    @Test
    fun failStillMovesARunningEntryOnlyWhichIsWhyCloseExists() {
        val queue = newQueue()
        queue.enqueue("a1", "printer-a")

        assertFalse("fail() cannot move a QUEUED entry", queue.fail("a1"))
        assertEquals(QueuedJobState.QUEUED, queue.get("a1")?.state)
    }
}
