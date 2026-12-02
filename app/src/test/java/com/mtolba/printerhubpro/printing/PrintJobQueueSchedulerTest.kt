package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Spec 33.3/33.4: the scheduler seam reorders due work and can never start anything else. */
class PrintJobQueueSchedulerTest {
    private var now = 1_000L

    private fun queue(scheduler: QueueScheduler?) = PrintJobQueue({ now }, scheduler)

    @Test fun withoutASchedulerPriorityOrderIsUnchanged() {
        val q = queue(null)
        q.enqueue("low", "p1", JobPriority.LOW)
        q.enqueue("high", "p1", JobPriority.HIGH)
        assertEquals("high", q.takeNext("p1")!!.id)
    }

    @Test fun schedulerCanReorderWaitingJobs() {
        val q = queue(QueueScheduler { _, waiting, _ -> waiting.last().id })
        q.enqueue("first", "p1", JobPriority.HIGH)
        q.enqueue("second", "p1", JobPriority.LOW)
        assertEquals("second", q.takeNext("p1")!!.id)
        assertEquals(QueuedJobState.QUEUED, q.get("first")!!.state)
    }

    @Test fun schedulerCannotStartAJobThatIsNotDue() {
        now = 1_000L
        val q = queue(QueueScheduler { _, _, _ -> "later" })
        q.enqueue("due", "p1")
        q.enqueue("later", "p1", notBeforeMs = 5_000L)
        assertEquals("due", q.takeNext("p1")!!.id)
        assertNull(q.get("later")!!.state.takeIf { it == QueuedJobState.RUNNING })
    }

    @Test fun schedulerCannotStartAnotherPrintersJobOrAnUnknownId() {
        val q = queue(QueueScheduler { _, _, _ -> "other-printer-job" })
        q.enqueue("mine", "p1")
        q.enqueue("other-printer-job", "p2")
        assertEquals("mine", q.takeNext("p1")!!.id)
        assertEquals(QueuedJobState.QUEUED, q.get("other-printer-job")!!.state)
    }

    @Test fun oneJobPerPrinterEvenWhenTheSchedulerAsks() {
        val q = queue(QueueScheduler { _, waiting, _ -> waiting.first().id })
        q.enqueue("a", "p1")
        q.enqueue("b", "p1")
        assertEquals("a", q.takeNext("p1")!!.id)
        assertNull(q.takeNext("p1"))
    }

    @Test fun schedulerSeesOnlyDueJobsOfThatPrinter() {
        var seen: List<String> = emptyList()
        val q = queue(QueueScheduler { _, waiting, _ -> seen = waiting.map { it.id }; null })
        q.enqueue("due", "p1")
        q.enqueue("later", "p1", notBeforeMs = 9_000L)
        q.enqueue("elsewhere", "p2")
        q.takeNext("p1")
        assertEquals(listOf("due"), seen)
    }
}
