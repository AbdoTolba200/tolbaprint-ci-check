package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    /**
     * The reason the merge is safe: two writers, two threads, interleaved, and nothing lost.
     *
     * Without one monitor for the file, a read-merge-write from one writer lands between the other's
     * read and its write, and the other's entry disappears - a loss that reads exactly like a job that
     * never completed. This drives both writers at once and then reads the file with a third journal.
     *
     * It has caught two real defects, and the second one needed a clock that does not move: the writers
     * here stamp every entry 1_000, exactly as the send path does when its writes land in the same
     * millisecond. Run 48262051025 lost KEY-B-1 outright (one writer's save deleted the other's entries).
     * Run 48264423813 kept it but read it back as SENDING after it had reached PRINTING, because
     * "newest timestamp wins" cannot order two writes stamped the same, so a stale entry won a tie and
     * moved a checkpoint backwards. The journal's write is now structural - the file is the base and only
     * the keys this operation wrote are laid over it - so neither loss nor regression depends on timing.
     */
    @Test
    fun twoWritersInterleavingLoseNothing() {
        val file = tempFile()
        val writerA = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L })
        val writerB = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L })
        val keys = (1..40).map { "KEY-A-$it" } + (1..40).map { "KEY-B-$it" }

        val threads = listOf(writerA to "A", writerB to "B").map { (journal, tag) ->
            Thread {
                for (i in 1..40) {
                    val k = "KEY-$tag-$i"
                    journal.begin(k, "printer-1")
                    journal.markSending(k)
                    journal.markAccepted(k, printerJobId = "id-$tag-$i")
                }
            }.apply { start() }
        }
        threads.forEach { it.join() }

        // Then both writers move their own half on, still at the same time: a move merges from the file,
        // and the merge must not resurrect or drop the other writer's keys.
        val movers = listOf(writerA to "A", writerB to "B").map { (journal, tag) ->
            Thread {
                for (i in 1..40) journal.markPrinting("KEY-$tag-$i")
            }.apply { start() }
        }
        movers.forEach { it.join() }

        val reader = JobCheckpointJournal(FileCheckpointStore(file), { 2_000L })
        for (k in keys) {
            val cp = reader.get(k)
            assertNotNull("$k was lost: two writers overwrote each other", cp)
            assertEquals("$k did not reach PRINTING", CheckpointStage.PRINTING, cp!!.stage)
            assertEquals(
                "$k lost the printer's handle",
                "id-" + k.removePrefix("KEY-"),
                cp.acceptanceReplies.last().printerJobId
            )
        }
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
