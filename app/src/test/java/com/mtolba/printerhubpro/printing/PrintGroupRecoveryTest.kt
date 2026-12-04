package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.mtolba.printerhubpro.printing.PrintGroupRecovery.PartAction

/** Row 36.4: a split job is planned as a group. Written, not compiled, not run by the author. */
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
