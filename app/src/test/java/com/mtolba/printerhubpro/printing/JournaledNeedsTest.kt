package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** runJournaled records the job's needs before it is sent. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class JournaledNeedsTest {
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })

    @Test
    fun `needs are on the checkpoint before the send starts`() = runBlocking {
        val j = journal()
        val needs = RecordedJobNeeds(pages = 7, copies = 2, mediaSize = "iso_a4_210x297mm")
        var seenInsideBlock: RecordedJobNeeds? = null
        var stageInsideBlock: CheckpointStage? = null
        val r = j.runJournaled("k", "p", needs = needs) {
            seenInsideBlock = j.recordedNeeds("k")
            stageInsideBlock = j.get("k")!!.stage
            Result.success(Unit)
        }
        assertEquals(true, r.isSuccess)
        assertEquals(needs, seenInsideBlock)
        assertEquals(CheckpointStage.SENDING, stageInsideBlock)
        assertEquals(needs, j.recordedNeeds("k"))
    }

    @Test
    fun `no needs given means nothing recorded, never a default`() = runBlocking {
        val j = journal()
        j.runJournaled("k", "p") { Result.success(Unit) }
        assertNull(j.recordedNeeds("k"))
        assertNull(j.get("k")!!.needs)
    }

    @Test
    fun `a refused duplicate does not record needs`() = runBlocking {
        val j = journal()
        j.runJournaled("k", "p") { Result.success(Unit) }
        val r = j.runJournaled("k", "p", needs = RecordedJobNeeds(pages = 3)) { Result.success(Unit) }
        assertEquals(true, r.isFailure)
        assertNull(j.recordedNeeds("k"))
    }
}

class JournaledGroupTest {
    @Test
    fun `group key and part index reach the checkpoint and absent ones stay null`() = runBlocking {
        val j = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })
        j.runJournaled("a", "pa", groupKey = "g", partIndex = 0) { Result.success(Unit) }
        j.runJournaled("b", "pb", groupKey = "g", partIndex = 1) { Result.success(Unit) }
        j.runJournaled("solo", "pc") { Result.success(Unit) }
        assertEquals(listOf("a", "b"), j.partsOf("g").map { it.idempotencyKey })
        assertEquals(listOf(0, 1), j.partsOf("g").map { it.partIndex })
        assertNull(j.get("solo")!!.groupKey)
        assertNull(j.get("solo")!!.partIndex)
    }
}
