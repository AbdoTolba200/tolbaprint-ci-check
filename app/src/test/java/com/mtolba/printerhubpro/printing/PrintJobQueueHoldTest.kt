package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 33.1: a job the user holds is a job that does not start, that says why it is not starting, and
 * that starts again the moment they release it.
 *
 * The three conditions this has to keep: the hold is only ever set by an explicit call (nothing here
 * infers one, and a fresh job is never held), it defaults off, and a held job is always visible as held
 * with its reason and releasable. The last test drives the whole path the way the screen does: hold,
 * read the row, release, watch the job start.
 */
class PrintJobQueueHoldTest {

    private fun queue(vararg ids: Pair<String, String>): PrintJobQueue {
        val q = PrintJobQueue(clock = { 1_000L })
        ids.forEach { (id, printer) -> assertTrue(q.enqueue(id, printer)) }
        return q
    }

    @Test
    fun `a fresh job is not held and starts on its own`() {
        val q = queue("k1" to "p1")
        assertNull(q.jobHoldReason("k1"))
        assertTrue(q.jobHoldReasons().isEmpty())
        assertEquals("k1", q.takeNext("p1")?.id)
    }

    @Test
    fun `a held job does not start and carries the reason the user gave`() {
        val q = queue("k1" to "p1")
        assertTrue(q.holdJob("k1", "أحتاج الورق أولًا"))
        assertNull("a held job must not start", q.takeNext("p1"))
        assertEquals(QueuedJobState.PAUSED, q.snapshot().first().state)
        assertEquals("أحتاج الورق أولًا", q.jobHoldReason("k1"))
    }

    @Test
    fun `releasing a held job lets it start and forgets the reason`() {
        val q = queue("k1" to "p1")
        q.holdJob("k1", "لاحقًا")
        assertTrue(q.releaseJob("k1"))
        assertNull("the reason belongs to the hold only", q.jobHoldReason("k1"))
        assertEquals(QueuedJobState.QUEUED, q.snapshot().first().state)
        assertEquals("k1", q.takeNext("p1")?.id)
    }

    @Test
    fun `a hold with no reason is refused, so a held job always says why`() {
        val q = queue("k1" to "p1")
        assertFalse(q.holdJob("k1", "   "))
        assertNull(q.jobHoldReason("k1"))
        // Nothing was held, so the job is still waiting its turn and starts when it is due.
        assertEquals("k1", q.takeNext("p1")?.id)
    }

    @Test
    fun `a running job cannot be held`() {
        val q = queue("k1" to "p1")
        assertNotNull(q.takeNext("p1"))
        assertFalse(q.holdJob("k1", "too late"))
    }

    @Test
    fun `release refuses a job that was not held`() {
        val q = queue("k1" to "p1")
        assertFalse(q.releaseJob("k1"))
        assertFalse(q.releaseJob("nope"))
    }

    @Test
    fun `cancelling a held job forgets the hold with it`() {
        val q = queue("k1" to "p1")
        q.holdJob("k1", "لاحقًا")
        assertTrue(q.cancel("k1"))
        assertNull(q.jobHoldReason("k1"))
    }

    @Test
    fun `the queue rows carry the user's hold with its reason`() {
        val q = queue("k1" to "p1")
        q.holdJob("k1", "أحتاج الورق أولًا")
        val payload = QueueRuntime.queueRowsPayload(
            jobs = q.snapshot(),
            printerNames = mapOf("p1" to "P1"),
            percents = emptyMap(),
            nowMs = 2_000L,
            jobHolds = q.jobHoldReasons()
        )
        @Suppress("UNCHECKED_CAST")
        val rows = payload["rows"] as List<Map<String, Any?>>
        val row = rows.first { it["jobId"] == "k1" }
        assertEquals(true, row["heldByUser"])
        assertEquals("أحتاج الورق أولًا", row["heldReason"])
        assertEquals("PAUSED", row["state"])
    }

    @Test
    fun `a job nobody held carries no hold in its row`() {
        val q = queue("k1" to "p1")
        val payload = QueueRuntime.queueRowsPayload(
            jobs = q.snapshot(),
            printerNames = mapOf("p1" to "P1"),
            percents = emptyMap(),
            nowMs = 2_000L,
            jobHolds = q.jobHoldReasons()
        )
        @Suppress("UNCHECKED_CAST")
        val row = (payload["rows"] as List<Map<String, Any?>>).first { it["jobId"] == "k1" }
        assertEquals(false, row["heldByUser"])
        assertNull(row["heldReason"])
    }

    @Test
    fun `set, hold and release end to end`() {
        val q = queue("k1" to "p1", "k2" to "p1")
        // Set: the user holds the first job with a reason of their own.
        assertTrue(q.holdJob("k1", "أنتظر ورقًا"))
        // Hold: it is not started, the next job is, and the row says held with the reason.
        assertEquals("k2", q.takeNext("p1")?.id)
        assertEquals(QueuedJobState.PAUSED, q.snapshot().first { it.id == "k1" }.state)
        assertEquals("أنتظر ورقًا", q.jobHoldReason("k1"))
        // Release: it waits again, and once the printer is free it starts.
        assertTrue(q.releaseJob("k1"))
        assertNull(q.takeNext("p1")) // k2 still holds the printer
        q.complete("k2")
        assertEquals("k1", q.takeNext("p1")?.id)
    }
}
