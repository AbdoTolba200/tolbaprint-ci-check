package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 33.1/33.2/33.5: the queue records when a job was accepted, when it started and when progress
 * was last reported, and states those facts without turning them into a verdict. An old heartbeat is
 * absence of news; the queue never calls a job stuck, and the threshold that decides when a gap is
 * worth showing to the user belongs to the caller.
 */
class PrintQueueProgressTest {
    private var now = 1_000L

    // Clock is the first parameter and the scheduler the second, so a trailing lambda would bind to
    // the scheduler. Name the argument.
    private fun q() = PrintJobQueue(clock = { now })

    @Test fun enqueueRecordsWhenTheJobWasAccepted() {
        val q = q(); now = 1_234L; q.enqueue("a", "p")
        assertEquals(1_234L, q.get("a")!!.enqueuedAtMs!!)
    }

    @Test fun aWaitingJobHasNoStartTime() {
        val q = q(); q.enqueue("a", "p")
        assertNull("a job that has not started cannot claim a start time", q.get("a")!!.startedAtMs)
    }

    @Test fun startingRecordsWhenItStartedAndLeavesProgressUnrecorded() {
        val q = q(); q.enqueue("a", "p"); now = 5_000L
        assertEquals("a", q.takeNext("p")!!.id)
        assertEquals(5_000L, q.get("a")!!.startedAtMs!!)
        assertNull("no progress was reported, so there is no progress time", q.get("a")!!.lastProgressAtMs)
    }

    @Test fun noProgressRecordIsNullAndNeverZero() {
        val q = q(); q.enqueue("a", "p"); now = 5_000L; q.takeNext("p")
        val p = q.runningProgress().single()
        assertEquals(5_000L, p.startedAtMs!!)
        assertNull(p.lastProgressAtMs)
    }

    @Test fun progressIsRecordedOnlyForARunningJob() {
        val q = q(); q.enqueue("a", "p"); q.enqueue("b", "p"); q.takeNext("p")
        assertFalse("a waiting job must not gain a heartbeat", q.noteProgress("b", 2_000L))
        assertTrue(q.noteProgress("a", 2_000L))
        assertEquals(2_000L, q.get("a")!!.lastProgressAtMs!!)
        assertNull(q.get("b")!!.lastProgressAtMs)
    }

    @Test fun progressOnAnUnknownJobIsRefused() {
        val q = q()
        assertFalse(q.noteProgress("nope", 2_000L))
    }

    @Test fun aFinishedJobCannotRegainAHeartbeat() {
        val q = q(); q.enqueue("a", "p"); q.takeNext("p"); q.complete("a")
        assertFalse(q.noteProgress("a", 9_000L))
        assertNull(q.get("a")!!.lastProgressAtMs)
    }

    @Test fun anOlderReportDoesNotMoveTheRecordBackwards() {
        val q = q(); q.enqueue("a", "p"); q.takeNext("p")
        q.noteProgress("a", 3_000L)
        q.noteProgress("a", 2_000L)
        assertEquals(3_000L, q.get("a")!!.lastProgressAtMs!!)
    }

    @Test fun runningProgressListsOnlyRunningJobs() {
        val q = q(); q.enqueue("a", "p"); q.enqueue("b", "p"); q.takeNext("p")
        assertEquals(listOf("a"), q.runningProgress().map { it.id })
    }

    @Test fun runningProgressCanBeAskedPerPrinter() {
        val q = q(); q.enqueue("a", "p1"); q.enqueue("b", "p2"); q.takeNext("p1"); q.takeNext("p2")
        assertEquals(listOf("b"), q.runningProgress("p2").map { it.id })
    }

    @Test fun anOldHeartbeatChangesNothingInTheQueue() {
        val q = q(); q.enqueue("a", "p"); q.takeNext("p"); q.noteProgress("a", 1_000L)
        now = 86_400_000L
        val p = q.runningProgress().single()
        assertEquals("the queue keeps the fact, it does not age the job out", 1_000L, p.lastProgressAtMs!!)
        assertEquals(QueuedJobState.RUNNING, q.get("a")!!.state)
        assertNull("no job starts behind a running one, however quiet it is", q.takeNext("p"))
    }
}
