package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.JobStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 34.7: a finished job reports three non-zero page marks (submitted, accepted, confirmed) instead of three zeros or
 * one. Mutation that turns the first two tests red: delete the recordUnitSubmitted / recordUnitAccepted lines in
 * recordJobConfirmed (PrinterJournalEvidence.kt); submitted and accepted come back 0.
 */
class JobCompletionMarksTest {
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore())

    private fun planned(j: JobCheckpointJournal, key: String, copies: Int, pages: Int) {
        j.begin(key, "p"); j.setPlan(key, copies, pages); j.markSending(key); j.markAccepted(key)
    }

    @Test fun `a completed job with no per-copy marks written reports all three marks at the plan total`() {
        val j = journal()
        planned(j, "k", 2, 3)
        // fixture guard: the job really starts with three zeros, so the test cannot pass on a preloaded record
        val before = j.progressOf("k")!!
        assertEquals(6, before.totalUnits)
        assertEquals(0, before.lastSubmittedUnit + before.lastAcceptedUnit + before.lastConfirmedUnit)

        assertTrue(applyPrinterJournalEvidence(j, "k", JobStatus.COMPLETED, true, "ipp:job-state=completed"))
        val p = j.progressOf("k")!!
        assertEquals(CheckpointStage.COMPLETED, j.get("k")?.stage)
        assertEquals(6, p.lastSubmittedUnit)
        assertEquals(6, p.lastAcceptedUnit)
        assertEquals(6, p.lastConfirmedUnit)
    }

    @Test fun `the marks survive a reload from the store`() {
        val store = InMemoryCheckpointStore()
        val j = JobCheckpointJournal(store)
        planned(j, "k", 1, 4)
        applyPrinterJournalEvidence(j, "k", JobStatus.COMPLETED, true, "ipp:job-state=completed")
        val reloaded = JobCheckpointJournal(store).progressOf("k")!!
        assertEquals(listOf(4, 4, 4), listOf(reloaded.lastSubmittedUnit, reloaded.lastAcceptedUnit, reloaded.lastConfirmedUnit))
    }

    @Test fun `an estimate or a job with no plan gets no marks`() {
        val j = journal()
        planned(j, "est", 1, 2)
        applyPrinterJournalEvidence(j, "est", JobStatus.COMPLETED, false, "ipp:estimate")
        val e = j.progressOf("est")!!
        assertEquals(0, e.lastSubmittedUnit + e.lastAcceptedUnit + e.lastConfirmedUnit)

        j.begin("noplan", "p"); j.markSending("noplan"); j.markAccepted("noplan")
        applyPrinterJournalEvidence(j, "noplan", JobStatus.COMPLETED, true, "ipp:job-state=completed")
        val n = j.progressOf("noplan")!!
        assertEquals(0, n.lastSubmittedUnit + n.lastAcceptedUnit + n.lastConfirmedUnit)
        assertEquals(CheckpointStage.COMPLETED, j.get("noplan")?.stage)
    }

    @Test fun `a completed job's marks never lower a mark already written`() {
        val j = journal()
        planned(j, "k", 1, 5)
        recordSubmittedCopy(j, "k", 1)
        applyPrinterJournalEvidence(j, "k", JobStatus.COMPLETED, true, "ipp:job-state=completed")
        assertEquals(5, j.progressOf("k")!!.lastSubmittedUnit)
    }
}
