package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 33.5: the queue counts its own retries, because it is the only thing that knows one happened.
 * A recorded 0 means "accepted, never retried"; null means nothing recorded it, and the two are not
 * interchangeable.
 */
class PrintQueueRetryTest {
    private var now = 1_000L
    private fun q() = PrintJobQueue(clock = { now })

    @Test fun aFreshJobIsRecordedAsNeverRetried() {
        val q = q(); q.enqueue("a", "p")
        assertEquals(0, q.get("a")!!.attempts)
    }

    @Test fun retryingAFailedJobCountsOneAndMakesItRunnableAgain() {
        val q = q(); q.enqueue("a", "p"); q.takeNext("p"); q.fail("a")
        assertTrue(q.retry("a"))
        assertEquals(1, q.get("a")!!.attempts)
        assertEquals(QueuedJobState.QUEUED, q.get("a")!!.state)
        assertEquals("a", q.takeNext("p")!!.id)
    }

    @Test fun retryingARunningJobIsRefused() {
        val q = q(); q.enqueue("a", "p"); q.takeNext("p")
        assertFalse("a job on the wire must not be sent twice", q.retry("a"))
        assertEquals(0, q.get("a")!!.attempts)
    }

    @Test fun retryingADoneJobIsRefused() {
        val q = q(); q.enqueue("a", "p"); q.takeNext("p"); q.complete("a")
        assertFalse(q.retry("a"))
        assertEquals(0, q.get("a")!!.attempts)
    }

    @Test fun aRetriedAttemptStartsWithNoTimesAtAll() {
        val q = q(); q.enqueue("a", "p"); q.takeNext("p"); q.noteProgress("a", 2_000L); q.fail("a")
        q.retry("a")
        assertNull("the old attempt's start time must not carry over", q.get("a")!!.startedAtMs)
        assertNull("the old attempt's progress record must not carry over", q.get("a")!!.lastProgressAtMs)
    }

    @Test fun aRetriedJobGoesBehindOneThatWasAlreadyWaiting() {
        val q = q(); q.enqueue("a", "p"); q.enqueue("b", "p")
        q.takeNext("p"); q.fail("a"); q.retry("a")
        assertEquals("b", q.takeNext("p")!!.id)
    }

    @Test fun attemptsAccumulateAcrossRetries() {
        val q = q(); q.enqueue("a", "p")
        repeat(3) { q.takeNext("p"); q.fail("a"); q.retry("a") }
        assertEquals(3, q.get("a")!!.attempts)
    }

    @Test fun aJobTheQueueDidNotCreateHasNoAttemptRecord() {
        val hand = QueuedJob("a", "p", JobPriority.NORMAL, 0L, 1L, QueuedJobState.QUEUED)
        assertNull("a job built elsewhere carries no count, and null is not zero", hand.attempts)
    }
}
