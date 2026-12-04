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

/** Row 36.4 support: a job split across printers. Written, not compiled, not run by the author. */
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
