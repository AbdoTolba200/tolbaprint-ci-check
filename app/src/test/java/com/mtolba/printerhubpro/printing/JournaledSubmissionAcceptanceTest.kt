package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The journal's ACCEPTED entry carries the printer's own handle for the job.
 *
 * Gate run 48239775713: the printer answered "Print-Job accepted: id=100 ... successful-ok" and the app
 * captured it ("ipp job tracking captured printerJobId=100"), but the journal wrote ACCEPTED with no id,
 * so the record could not name the job the printer was holding. A person reading the record could not
 * ask the printer about that job, and the harness could not either.
 */
class JournaledSubmissionAcceptanceTest {

    private val key = "PREPARED_FILES|printer-1|IPP|AUTO|1|PORTRAIT|UNKNOWN|UNKNOWN|AUTO|AUTO|All||Auto|hash"

    private fun checkpoint(store: InMemoryCheckpointStore): JobCheckpoint? =
        store.load().firstOrNull { it.idempotencyKey == key }

    @Test
    fun theAcceptedEntryRecordsThePrintersJobIdAndWhereItCameFrom() = runBlocking {
        val store = InMemoryCheckpointStore()
        val journal = JobCheckpointJournal(store, { 1_000L })
        var reads = 0
        val result = journal.runJournaled(
            key = key,
            printerId = "printer-1",
            acceptedJobId = { reads++; "100" },
            block = { Result.success(Unit) }
        )
        assertTrue("the submission must be reported as accepted", result.isSuccess)
        val cp = checkpoint(store)
        assertNotNull("the journal must hold this submission", cp)
        assertEquals(CheckpointStage.ACCEPTED, cp!!.stage)
        val last = cp.acceptanceReplies.lastOrNull()
        assertNotNull("ACCEPTED must record the acceptance it rests on", last)
        assertEquals("100", last!!.printerJobId)
        assertEquals("IPP_PRINT_JOB_RESPONSE", cp.evidenceSource)
        assertEquals("the id is read once, after the send", 1, reads)
    }

    @Test
    fun anAcceptanceWithoutAJobIdRecordsNoneAndInventsNone() = runBlocking {
        val store = InMemoryCheckpointStore()
        val journal = JobCheckpointJournal(store, { 1_000L })
        journal.runJournaled(key = key, printerId = "printer-1", block = { Result.success(Unit) })
        val cp = checkpoint(store)
        assertEquals(CheckpointStage.ACCEPTED, cp!!.stage)
        assertEquals("", cp.acceptanceReplies.last().printerJobId)
    }

    @Test
    fun aFailedSendNeverReadsTheJobId() = runBlocking {
        val store = InMemoryCheckpointStore()
        val journal = JobCheckpointJournal(store, { 1_000L })
        var reads = 0
        runCatching<Result<Unit>> {
            journal.runJournaled<Unit>(
                key = key,
                printerId = "printer-1",
                acceptedJobId = { reads++; "100" },
                block = { throw IllegalStateException("the transport refused") }
            )
        }
        assertEquals("a failed send has no acceptance to describe", 0, reads)
        assertEquals(CheckpointStage.FAILED, checkpoint(store)!!.stage)
    }
}
