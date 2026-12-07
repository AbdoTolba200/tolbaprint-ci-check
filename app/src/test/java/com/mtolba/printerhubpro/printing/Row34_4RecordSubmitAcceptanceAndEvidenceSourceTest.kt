package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.JobStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Row 34.4: the record keeps when the job was handed over, what the printer answered when it took it, and where
 * each piece of evidence came from - and keeps them across a restart, through the production file store.
 *
 * Reach: JobCheckpointJournal.markSending writes submittedAtMs, markAccepted appends the printer's reply,
 * move() stamps evidenceSource, applyPrinterJournalEvidence (PrinterJournalEvidence.kt:34 and :47) is the
 * production caller that passes the source in, and FileCheckpointStore is the store the repository uses.
 *
 * What this does NOT cover: the printer's side. The acceptance below is what the app records from an answer,
 * not a real printer answering.
 */
@RunWith(RobolectricTestRunner::class) // real org.json for the file store
class Row34_4RecordSubmitAcceptanceAndEvidenceSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    /**
     * Mutation that must make it fail: drop submittedAtMs from move(), or the acceptance append, or the
     * evidenceSource assignment. Each assertion names the field it is about.
     */
    @Test
    fun theRecordSaysWhenItWasSentWhatThePrinterAnsweredAndWhereTheEvidenceCameFrom() {
        val file: File = tmp.newFile("cp.json")
        var now = 1_000L
        val journal = JobCheckpointJournal(FileCheckpointStore(file), { now })
        journal.begin("k", "p1")
        // Prepared is not sent: nothing may date the handover before it happened.
        assertEquals(0L, journal.get("k")!!.submittedAtMs)

        now = 2_000L
        assertTrue(journal.markSending("k"))
        assertEquals(2_000L, journal.get("k")!!.submittedAtMs)

        now = 3_000L
        assertTrue(journal.markAccepted("k", printerJobId = "printer-job-9", source = "IPP_PRINT_JOB_ACCEPTED"))
        val accepted = journal.get("k")!!
        assertEquals(1, accepted.acceptanceReplies.size)
        val reply = accepted.acceptanceReplies.single()
        assertEquals(3_000L, reply.atMs)
        assertEquals(CheckpointStage.ACCEPTED, reply.stage)
        assertEquals("printer-job-9", reply.printerJobId)
        assertEquals("IPP_PRINT_JOB_ACCEPTED", accepted.evidenceSource)

        now = 4_000L
        assertTrue(journal.markPrinting("k", source = "IPP_GET_JOB_ATTRIBUTES"))
        assertEquals("IPP_GET_JOB_ATTRIBUTES", journal.get("k")!!.evidenceSource)
        // The handover time is the first one, not the latest thing that happened.
        assertEquals(2_000L, journal.get("k")!!.submittedAtMs)

        // A new process reads the same file: the three fields survive the production serialisation.
        val reloaded = JobCheckpointJournal(FileCheckpointStore(file), { 5_000L }).get("k")!!
        assertEquals(CheckpointStage.PRINTING, reloaded.stage)
        assertEquals(2_000L, reloaded.submittedAtMs)
        assertEquals("IPP_GET_JOB_ATTRIBUTES", reloaded.evidenceSource)
        assertEquals("printer-job-9", reloaded.acceptanceReplies.single().printerJobId)
    }

    /**
     * The production caller is what names the source: the printer's own job-state answer moves the checkpoint
     * and the source is recorded with it.
     * Mutation that must make it fail: call markPrinting/markCompletedConfirmed without the source argument in
     * applyPrinterJournalEvidence.
     */
    @Test
    fun thePrintersOwnAnswerIsRecordedWithItsSource() {
        var now = 1_000L
        val journal = JobCheckpointJournal(InMemoryCheckpointStore(), { now })
        journal.begin("k", "p1")
        journal.markSending("k")
        journal.markAccepted("k")
        now = 2_000L
        assertTrue(applyPrinterJournalEvidence(journal, "k", JobStatus.PRINTING, confirmedComplete = false, evidence = "job-state=5"))
        assertEquals("IPP_GET_JOB_ATTRIBUTES", journal.get("k")!!.evidenceSource)

        now = 3_000L
        assertTrue(
            applyPrinterJournalEvidence(
                journal,
                "k",
                JobStatus.COMPLETED,
                confirmedComplete = true,
                evidence = "job-state=9 jobId=printer-job-9"
            )
        )
        assertEquals(CheckpointStage.COMPLETED, journal.get("k")!!.stage)
        assertEquals("IPP_GET_JOB_ATTRIBUTES", journal.get("k")!!.evidenceSource)
    }

    /**
     * A record written before these fields existed reads as "not recorded", never as a time or a source that
     * was never written.
     * Mutation that must make it fail: defaulting submittedAtMs to the current clock on load, or evidenceSource
     * to "app".
     */
    @Test
    fun anOlderRecordReadsAsNotRecorded() {
        val file: File = tmp.newFile("old.json")
        file.writeText(
            """[{"key":"old","printerId":"p1","stage":"ACCEPTED","attempt":1,"updatedAtMs":900,"detail":"",""" +
                """"progress":{"copies":1,"pagesPerCopy":1,"lastSubmittedUnit":1,"lastAcceptedUnit":1,""" +
                """"lastConfirmedUnit":0},"hasPlan":true}]"""
        )
        val loaded = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L }).get("old")!!
        assertEquals(CheckpointStage.ACCEPTED, loaded.stage)
        assertEquals(0L, loaded.submittedAtMs)
        assertEquals("", loaded.evidenceSource)
        assertTrue(loaded.acceptanceReplies.isEmpty())
    }
}
