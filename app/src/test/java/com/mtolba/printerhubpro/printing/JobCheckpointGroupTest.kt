package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Row 36.4 support: a job split across printers. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
@RunWith(RobolectricTestRunner::class)
class JobCheckpointGroupTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `two parts of one group are stored and read back independently`() {
        val file = tmp.newFile("cp.json")
        val j = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L })
        assertTrue(j.begin("k-a", "printer-a", groupKey = "g1", partIndex = 0) is BeginDecision.Proceed)
        assertTrue(j.begin("k-b", "printer-b", groupKey = "g1", partIndex = 1) is BeginDecision.Proceed)
        assertTrue(j.markSending("k-a"))
        val reloaded = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L })
        val a = reloaded.get("k-a")!!
        val b = reloaded.get("k-b")!!
        assertEquals("g1", a.groupKey); assertEquals(0, a.partIndex); assertEquals("printer-a", a.printerId)
        assertEquals("g1", b.groupKey); assertEquals(1, b.partIndex); assertEquals("printer-b", b.printerId)
        assertEquals(CheckpointStage.SENDING, a.stage)
        assertEquals(CheckpointStage.PREPARED, b.stage)
    }

    @Test
    fun `a checkpoint without a group key still round trips and has none`() {
        val file = tmp.newFile("cp2.json")
        JobCheckpointJournal(FileCheckpointStore(file), { 1_000L }).begin("solo", "printer-a")
        val back = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L }).get("solo")!!
        assertNull(back.groupKey)
        assertNull(back.partIndex)
        assertEquals("printer-a", back.printerId)
        assertFalse(file.readText().contains("groupKey"))
    }

    @Test
    fun `an old file written before the fields existed loads with no group`() {
        val file = tmp.newFile("cp3.json")
        file.writeText("""[{"key":"old","printerId":"p","stage":"PREPARED","attempt":1,"updatedAtMs":5,"detail":""}]""")
        val cp = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L }).get("old")!!
        assertNull(cp.groupKey)
        assertNull(cp.partIndex)
    }
}

/** Linking of the parts of a split job (36.4). Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
@RunWith(RobolectricTestRunner::class)
class JobCheckpointGroupLinkTest {
    private var now = 1_000L
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), { now })

    @Test
    fun `parts are returned in part order and other jobs are left out`() {
        val j = journal()
        j.begin("k-b", "printer-b", "g1", 1)
        j.begin("k-a", "printer-a", "g1", 0)
        j.begin("other", "printer-c", "g2", 0)
        j.begin("solo", "printer-d")
        assertEquals(listOf("k-a", "k-b"), j.partsOf("g1").map { it.idempotencyKey })
        assertTrue(j.partsOf("nope").isEmpty())
        assertTrue(j.partsOf("").isEmpty())
        assertNull(j.groupStatus("nope"))
    }

    @Test
    fun `one part uncertain keeps the whole job uncertain and unfinished`() {
        val j = journal()
        j.begin("k-a", "printer-a", "g1", 0); j.markSending("k-a"); j.markAccepted("k-a")
        j.markCompletedConfirmed("k-a", "printer reported completed")
        j.begin("k-b", "printer-b", "g1", 1); j.markSending("k-b")
        j.recoverAfterRestart()
        val s = j.groupStatus("g1")!!
        assertEquals(listOf("printer-a", "printer-b"), s.printerIds)
        assertFalse(s.finished)
        assertEquals(listOf("k-b"), s.unfinished.map { it.idempotencyKey })
        assertEquals(listOf("k-b"), s.uncertain.map { it.idempotencyKey })
        assertEquals(CheckpointStage.COMPLETED, j.get("k-a")!!.stage)
    }

    @Test
    fun `the group is finished only when every part is finished`() {
        val j = journal()
        j.begin("k-a", "printer-a", "g1", 0); j.markSending("k-a"); j.markAccepted("k-a")
        j.markCompletedConfirmed("k-a", "printer reported completed")
        assertTrue(j.groupStatus("g1")!!.finished)
        j.begin("k-b", "printer-b", "g1", 1)
        assertFalse(j.groupStatus("g1")!!.finished)
    }

    @Test
    fun `resume candidates carry the group of each part`() {
        val j = journal()
        j.begin("k-a", "printer-a", "g1", 0)
        j.begin("solo", "printer-d")
        val c = j.resumeCandidates().associateBy { it.idempotencyKey }
        assertEquals("g1", c.getValue("k-a").groupKey)
        assertEquals(0, c.getValue("k-a").partIndex)
        assertNull(c.getValue("solo").groupKey)
    }
}
