package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Row 34.25 approval record. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
@RunWith(RobolectricTestRunner::class)
class JobCheckpointApprovalTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000L

    @Test
    fun `an answer is recorded, survives a restart and keeps the plan audit and printer`() {
        val file = tmp.newFile("cp.json")
        val j = JobCheckpointJournal(FileCheckpointStore(file), { now })
        j.begin("k", "pa"); j.markSending("k"); j.markUncertain("k", "interrupted")
        now = 2_000L
        assertTrue(j.recordApproval("k", ApprovalAnswer.APPROVED, "pb", listOf("job=k original=pa target=pb", "ALTERNATIVE_CHOSEN")))
        val back = JobCheckpointJournal(FileCheckpointStore(file), { now }).approvalsOf("k").single()
        assertEquals(ApprovalAnswer.APPROVED, back.answer)
        assertEquals(2_000L, back.atMs)
        assertEquals("pb", back.alternativePrinterId)
        assertEquals(listOf("job=k original=pa target=pb", "ALTERNATIVE_CHOSEN"), back.planAudit)
    }

    @Test
    fun `answers are append only and a later one does not replace an earlier one`() {
        val j = JobCheckpointJournal(InMemoryCheckpointStore(), { now })
        j.begin("k", "pa")
        j.recordApproval("k", ApprovalAnswer.DECLINED)
        now = 5_000L
        j.recordApproval("k", ApprovalAnswer.APPROVED, "pb")
        assertEquals(listOf(ApprovalAnswer.DECLINED, ApprovalAnswer.APPROVED), j.approvalsOf("k").map { it.answer })
        assertEquals(listOf(1_000L, 5_000L), j.approvalsOf("k").map { it.atMs })
    }

    @Test
    fun `recording leaves stage and timestamp alone, works on a finished job, refuses an unknown key`() {
        val j = JobCheckpointJournal(InMemoryCheckpointStore(), { now })
        j.begin("k", "pa"); j.markSending("k"); j.markFailed("k", "gone")
        val before = j.get("k")!!
        now = 9_000L
        assertTrue(j.recordApproval("k", ApprovalAnswer.APPROVED))
        val after = j.get("k")!!
        assertEquals(before.stage, after.stage)
        assertEquals(before.updatedAtMs, after.updatedAtMs)
        assertFalse(j.recordApproval("missing", ApprovalAnswer.APPROVED))
        assertTrue(j.approvalsOf("missing").isEmpty())
    }

    @Test
    fun `a job never asked has no approvals, also after a file round trip`() {
        val file = tmp.newFile("cp2.json")
        JobCheckpointJournal(FileCheckpointStore(file), { now }).begin("k", "pa")
        assertTrue(JobCheckpointJournal(FileCheckpointStore(file), { now }).approvalsOf("k").isEmpty())
        assertFalse(file.readText().contains("approvals"))
    }
}
