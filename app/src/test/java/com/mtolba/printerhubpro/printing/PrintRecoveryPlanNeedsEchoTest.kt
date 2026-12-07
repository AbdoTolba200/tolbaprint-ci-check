package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.flutter.RecoveryPlanPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 34.11: a recovery plan must state the settings it is preserving, not only that the order is kept.
 *
 * Every case goes through the planner and then through the bridge shape the screen reads, so a field
 * that stops being copied from the needs, or stops being sent, fails here rather than on the card.
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class PrintRecoveryPlanNeedsEchoTest {
    private fun planOf(needs: JobNeeds) = PrintRecoveryPlanner.plan(
        jobId = "job-1",
        needs = needs,
        progress = emptyList(),
        originalPrinterId = "printer-a",
        originalMayStillBeRunning = false,
        candidates = emptyList()
    )

    @Test
    fun `collation the job asked for is stated on the plan and sent to the screen`() {
        val plan = planOf(JobNeeds(copies = 3, collate = true))
        assertEquals(true, plan.collate)
        assertEquals(true, RecoveryPlanPayload.planMap(plan)["collate"])
    }

    @Test
    fun `collation nobody asked for stays null rather than false`() {
        val plan = planOf(JobNeeds(copies = 3))
        assertNull(plan.collate)
        assertNull(RecoveryPlanPayload.planMap(plan)["collate"])
    }

    @Test
    fun `the duplex flag the plan was built with is stated`() {
        val plan = planOf(JobNeeds(copies = 1, wantsDuplex = true))
        assertEquals(true, plan.duplex)
        assertEquals(true, RecoveryPlanPayload.planMap(plan)["duplex"])
    }

    @Test
    fun `the flip edge is carried when the job named one`() {
        val plan = planOf(JobNeeds(wantsDuplex = true, flipEdge = "short"))
        assertEquals("short", plan.flipEdge)
        assertEquals("short", RecoveryPlanPayload.planMap(plan)["flipEdge"])
    }

    @Test
    fun `paper sizes are carried in the order the reader reported them`() {
        val plan = planOf(JobNeeds(pageSizes = listOf("A4", "A5")))
        assertEquals(listOf("A4", "A5"), plan.paperSizes)
        assertEquals(listOf("A4", "A5"), RecoveryPlanPayload.planMap(plan)["paperSizes"])
    }

    @Test
    fun `a job that named no paper size sends an empty list, not a guess`() {
        val plan = planOf(JobNeeds())
        assertEquals(emptyList<String>(), plan.paperSizes)
        assertEquals(emptyList<String>(), RecoveryPlanPayload.planMap(plan)["paperSizes"])
    }
}
