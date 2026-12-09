package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A checkpoint written by one repository instance can be moved by another.
 *
 * Gate run 48253756875: the send wrote ACCEPTED with the printer's job id (acceptedAs=100) from the
 * activity's repository instance, and the poll that moves it to PRINTING and COMPLETED runs in
 * LiveStatusMonitorService's own instance. Each instance keeps its own in-memory map over the same
 * file, so the poll found no entry for the key, wrote nothing, and the journal stayed ACCEPTED for 150
 * polls while the device answered job=100:completed. The file is the record, so an instance that does
 * not hold a key has to read it before saying it cannot move it.
 */
class JobCheckpointCrossInstanceTest {

    private val key = "PREPARED_FILES|printer-1|IPP|AUTO|1|PORTRAIT|UNKNOWN|UNKNOWN|AUTO|AUTO|All||Auto|hash"

    private fun tempFile(): File = File.createTempFile("job-checkpoints", ".json").also { it.delete() }

    @Test
    fun anInstanceThatNeverSawTheEntryCanStillMoveIt() {
        val file = tempFile()
        // The poll's instance is built first, before the send wrote anything: its map is empty.
        val pollerSide = JobCheckpointJournal(FileCheckpointStore(file), { 2_000L })
        val sendSide = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L })
        sendSide.begin(key, "printer-1")
        sendSide.markSending(key)
        sendSide.markAccepted(key, printerJobId = "100")
        assertEquals(CheckpointStage.ACCEPTED, sendSide.get(key)!!.stage)

        // The printer reports processing. The poll's instance has to read the file, then move it.
        assertTrue("the poll's instance could not move an entry it had not loaded", pollerSide.markPrinting(key))

        val reader = JobCheckpointJournal(FileCheckpointStore(file), { 3_000L })
        val onDisk = reader.get(key)
        assertEquals(CheckpointStage.PRINTING, onDisk!!.stage)
        assertEquals(
            "the printer's handle must survive the move",
            "100",
            onDisk.acceptanceReplies.last().printerJobId
        )
    }

    @Test
    fun theMergedMoveKeepsTheOtherEntriesTheFileHolds() {
        val file = tempFile()
        val pollerSide = JobCheckpointJournal(FileCheckpointStore(file), { 2_000L })
        val sendSide = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L })
        val otherKey = "PREPARED_FILES|printer-2|IPP|AUTO|1|PORTRAIT|UNKNOWN|UNKNOWN|AUTO|AUTO|All||Auto|hash2"
        sendSide.begin(key, "printer-1")
        sendSide.markSending(key)
        sendSide.markAccepted(key, printerJobId = "100")
        sendSide.begin(otherKey, "printer-2")
        sendSide.markSending(otherKey)
        sendSide.markAccepted(otherKey, printerJobId = "200")

        pollerSide.markPrinting(key)

        val reader = JobCheckpointJournal(FileCheckpointStore(file), { 3_000L })
        assertEquals(CheckpointStage.PRINTING, reader.get(key)!!.stage)
        assertEquals(
            "a merge must not drop a job this instance never touched",
            CheckpointStage.ACCEPTED,
            reader.get(otherKey)!!.stage
        )
    }
}
