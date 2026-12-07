package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.mtolba.printerhubpro.printing.PrintGroupRecovery.PartAction

/** Row 36.4: a split job is planned as a group. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class PrintGroupRecoveryTest {
    private val j = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })

    private fun complete(key: String, printer: String, idx: Int) {
        j.begin(key, printer, "g", idx); j.markSending(key); j.markAccepted(key)
        j.markCompletedConfirmed(key, "printer reported completed")
    }

    @Test
    fun `a failed part is never read as done and is offered back to its own printer`() {
        complete("a", "pa", 0)
        j.begin("b", "pb", "g", 1); j.markSending("b"); j.markFailed("b", "printer refused")
        val plan = PrintGroupRecovery.plan(j, "g")!!
        assertFalse(plan.done)
        assertTrue(plan.needsUserApproval)
        assertEquals(listOf("b"), plan.failedKeys)
        assertEquals(PartAction.LEAVE_ALONE, plan.parts.first { it.key == "a" }.action)
        val b = plan.parts.first { it.key == "b" }
        assertEquals(PartAction.OFFER_RESEND_FAILED, b.action)
        assertEquals("pb", b.printerId)
    }

    @Test
    fun `an interrupted part asks the user and the finished sibling is untouched`() {
        complete("a", "pa", 0)
        j.begin("b", "pb", "g", 1); j.markSending("b")
        j.recoverAfterRestart()
        val plan = PrintGroupRecovery.plan(j, "g")!!
        assertEquals(listOf("b"), plan.uncertainKeys)
        assertTrue(plan.needsUserApproval)
        assertFalse(plan.done)
        assertEquals(listOf(PartAction.LEAVE_ALONE, PartAction.ASK_USER_UNCERTAIN), plan.parts.map { it.action })
    }

    @Test
    fun `done only when every part completed, and an open part only waits`() {
        complete("a", "pa", 0)
        j.begin("b", "pb", "g", 1)
        val open = PrintGroupRecovery.plan(j, "g")!!
        assertFalse(open.done)
        assertFalse(open.needsUserApproval)
        assertEquals(PartAction.WAIT, open.parts.last().action)
        j.markSending("b"); j.markAccepted("b"); j.markCompletedConfirmed("b", "printer reported completed")
        assertTrue(PrintGroupRecovery.plan(j, "g")!!.done)
    }

    @Test
    fun `an unknown group has no plan`() {
        assertNull(PrintGroupRecovery.plan(j, "missing"))
    }
}

/** 36.4: group-aware retention and the recovery-on-start report. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class PrintGroupRetentionAndStartTest {
    private var now = 1_000L
    private val day = 24L * 60 * 60 * 1000
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), { now }, retentionMs = day)

    private fun done(j: JobCheckpointJournal, key: String, g: String, idx: Int) {
        j.begin(key, "p$idx", g, idx); j.markSending(key); j.markAccepted(key)
        j.markCompletedConfirmed(key, "printer reported completed")
    }

    @Test
    fun `a finished part is kept while a sibling is still open, however old`() {
        val j = journal()
        done(j, "a", "g", 0)
        j.begin("b", "p1", "g", 1)
        now += 3 * day
        j.begin("trigger", "px")
        assertEquals(listOf("a", "b"), j.partsOf("g").map { it.idempotencyKey })
    }

    @Test
    fun `a group is dropped whole only when all parts are terminal and old`() {
        val j = journal()
        done(j, "a", "g", 0)
        now += day / 2
        done(j, "b", "g", 1)
        now += day - 1 // a is over 24h old, b is not
        j.begin("t1", "px")
        assertEquals(2, j.partsOf("g").size)
        now += 2
        j.begin("t2", "px")
        assertTrue(j.partsOf("g").isEmpty())
    }

    @Test
    fun `a group of failed and finished parts is kept together then dropped together`() {
        val j = journal()
        done(j, "a", "g", 0)
        j.begin("b", "p1", "g", 1); j.markSending("b"); j.markFailed("b", "refused")
        now += day - 1
        j.begin("t1", "px")
        assertEquals(2, j.partsOf("g").size)
        now += 2
        j.begin("t2", "px")
        assertTrue(j.partsOf("g").isEmpty())
    }

    @Test
    fun `an ungrouped finished job is still pruned on its own`() {
        val j = journal()
        j.begin("solo", "p"); j.markSending("solo"); j.markAccepted("solo")
        j.markCompletedConfirmed("solo", "printer reported completed")
        now += day + 1
        j.begin("t", "px")
        assertNull(j.get("solo"))
    }

    @Test
    fun `the start report plans a split job with the finished sibling from the journal`() {
        val j = journal()
        done(j, "a", "g", 0)
        j.begin("b", "p1", "g", 1); j.markSending("b")
        val recovered = j.recoverAfterRestart()
        assertEquals(listOf("b"), recovered.map { it.idempotencyKey })
        val report = PrintRecoveryOnStart.report(recovered, now, j::partsOf)
        val g = report.groups.single()
        assertEquals("g", g.groupKey)
        assertEquals(2, g.parts.size)
        assertFalse(g.done)
        assertEquals(listOf("b"), g.uncertainKeys)
        assertEquals("g", report.items.single().groupKey)
        val noJournal = PrintRecoveryOnStart.report(recovered, now)
        assertEquals(1, noJournal.groups.single().parts.size)
    }

    @Test
    fun `a report with no split job has no groups`() {
        val j = journal()
        j.begin("solo", "p"); j.markSending("solo")
        assertTrue(PrintRecoveryOnStart.report(j.recoverAfterRestart(), now, j::partsOf).groups.isEmpty())
    }
}
