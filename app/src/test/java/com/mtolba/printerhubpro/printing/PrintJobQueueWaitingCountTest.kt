package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 29/33: what "how many are waiting" counts.
 *
 * The number is asked by the lane - "is anything queued behind this printer" - and the two ways to
 * get it wrong are both plausible and both silent: counting every entry the queue holds, and counting
 * a job that has already taken its turn. Neither would fail anything else in the suite, because the
 * delegation compiles either way, so the arithmetic is pinned here against a queue of known shape.
 *
 * Nothing here sends, starts a thread or waits on a lock: the queue is pure state and this test is
 * the whole of its evidence.
 */
class PrintJobQueueWaitingCountTest {

    /** A fixed clock so a job is always due and takeNext never depends on the wall clock. */
    private fun newQueue() = PrintJobQueue(clock = { 1_000L })

    @Test
    fun countsOnlyTheQueuedEntriesForThePrinterAsked() {
        val queue = newQueue()
        queue.enqueue("a1", "printer-a")
        queue.enqueue("a2", "printer-a")
        queue.enqueue("a3", "printer-a")
        queue.enqueue("b1", "printer-b")
        // a1 takes its turn: it is RUNNING from here on, which is not waiting.
        assertTrue("the first job for printer-a must start", queue.takeNext("printer-a") != null)

        assertEquals("four entries exist, and only two of them are waiting for printer-a", 4, queue.snapshot().size)
        assertEquals("a2 and a3 are waiting for printer-a", 2, queue.waitingCount("printer-a"))
        assertEquals("printer-b's job is not printer-a's", 1, queue.waitingCount("printer-b"))
        assertEquals("a printer with nothing queued waits for nothing", 0, queue.waitingCount("printer-c"))
    }

    @Test
    fun aFinishedOrCanceledEntryIsNotWaiting() {
        val queue = newQueue()
        queue.enqueue("a1", "printer-a")
        queue.enqueue("a2", "printer-a")
        queue.enqueue("a3", "printer-a")
        queue.takeNext("printer-a")
        assertTrue(queue.complete("a1"))
        assertTrue(queue.cancel("a3"))

        assertEquals("only a2 is still waiting", 1, queue.waitingCount("printer-a"))
    }

    @Test
    fun aHeldJobIsHeldRatherThanWaitingAndCountsAgainWhenReleased() {
        val queue = newQueue()
        queue.enqueue("a1", "printer-a")
        queue.enqueue("a2", "printer-a")
        assertTrue(queue.holdJob("a2", "held by the user"))

        assertEquals("a paused job is held by a person, not waiting its turn", 1, queue.waitingCount("printer-a"))

        assertTrue(queue.releaseJob("a2"))
        assertEquals("releasing puts it back in the line", 2, queue.waitingCount("printer-a"))
    }

    @Test
    fun theSchedulerAnswersFromTheQueueAndFilesABlankPrinterUnderTheUnknownLane() {
        val queue = newQueue()
        queue.enqueue("a1", "printer-a")
        queue.enqueue("a2", "printer-a")
        queue.enqueue("u1", "unknown")
        val scheduler = PrintTurnScheduler(queue = queue)

        assertEquals("the scheduler's answer is the queue's", 2, scheduler.waitingCount("printer-a"))
        assertEquals("a blank printer id is the lane run() files jobs under", 1, scheduler.waitingCount(""))
        assertEquals("and that lane is the same one a caller can ask for by name", 1, scheduler.waitingCount("unknown"))
    }
}
