package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** assignGroup: the original job joins its recovery group. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class JobCheckpointAssignGroupTest {
    private var now = 1_000L
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), { now })

    @Test
    fun `an ordinary job joins a group as part 0 and shows with the recovery part`() {
        val j = journal()
        j.begin("orig", "pa"); j.markSending("orig"); j.markUncertain("orig", "interrupted")
        assertTrue(j.assignGroup("orig", "g"))
        j.begin("rec", "pb", "g", 1)
        val s = j.groupStatus("g")!!
        assertEquals(listOf("orig", "rec"), s.parts.map { it.idempotencyKey })
        assertEquals(listOf(0, 1), s.parts.map { it.partIndex })
        assertEquals(listOf("pa", "pb"), s.printerIds)
        assertEquals(CheckpointStage.UNKNOWN, j.get("orig")!!.stage)
        assertEquals(1_000L, j.get("orig")!!.updatedAtMs)
    }

    @Test
    fun `assigning the same group and index again is true and changes nothing`() {
        val j = journal()
        j.begin("orig", "pa")
        assertTrue(j.assignGroup("orig", "g", 0))
        assertTrue(j.assignGroup("orig", "g", 0))
        assertFalse(j.assignGroup("orig", "g", 2))
        assertEquals(0, j.get("orig")!!.partIndex)
    }

    @Test
    fun `a checkpoint already in another group is never re-homed`() {
        val j = journal()
        j.begin("orig", "pa", "g1", 0)
        assertFalse(j.assignGroup("orig", "g2"))
        assertEquals("g1", j.get("orig")!!.groupKey)
    }

    @Test
    fun `unknown key, blank group, negative index and a taken index are refused`() {
        val j = journal()
        j.begin("a", "pa"); j.begin("b", "pb", "g", 0)
        assertFalse(j.assignGroup("missing", "g"))
        assertFalse(j.assignGroup("a", " "))
        assertFalse(j.assignGroup("a", "g", -1))
        assertFalse(j.assignGroup("a", "g", 0))
        assertNull(j.get("a")!!.groupKey)
    }

    @Test
    fun `a finished job can be linked without rewriting its stage`() {
        val j = journal()
        j.begin("orig", "pa"); j.markSending("orig"); j.markAccepted("orig")
        j.markCompletedConfirmed("orig", "printer reported completed")
        assertTrue(j.assignGroup("orig", "g"))
        assertEquals(CheckpointStage.COMPLETED, j.get("orig")!!.stage)
        assertEquals("g", j.get("orig")!!.groupKey)
    }
}
