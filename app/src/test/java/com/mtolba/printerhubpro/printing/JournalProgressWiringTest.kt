package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.JobStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/**
 * Spec 34.2 / 34.7: the progress record a real job gets, not one only a test can produce.
 *
 * These cover the three things the production path now does: a submission writes the plan it is measured
 * in, a transport records the pages of a copy it has written, and the printer's own completed answer
 * confirms the plan's units. They do not cover the transport call sites themselves, which need Android.
 *
 * Written, never compiled and never run: there is no Kotlin toolchain on the machine this was written on.
 * The applier's android job has to show this file compiling and these tests passing.
 */
class JournalProgressWiringTest {

    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore())

    private fun accepted(journal: JobCheckpointJournal, copies: Int, pagesPerCopy: Int): String {
        val key = "k"
        journal.begin(key, "p")
        journal.setPlan(key, copies, pagesPerCopy)
        journal.markSending(key)
        journal.markAccepted(key)
        return key
    }

    @Test fun `a submission with needs records its plan before sending`() = runBlocking {
        val journal = journal()
        val result = journal.runJournaled("k", "p", needs = RecordedJobNeeds(pages = 4, copies = 2)) {
            Result.success(Unit)
        }
        assertTrue(result.isSuccess)
        val progress = journal.progressOf("k")
        assertNotNull(progress)
        assertEquals(2, progress!!.copies)
        assertEquals(4, progress.pagesPerCopy)
        assertEquals(8, progress.totalUnits)
    }

    @Test fun `a selected page count is what one copy prints`() = runBlocking {
        val journal = journal()
        journal.runJournaled("k", "p", needs = RecordedJobNeeds(pages = 10, copies = 1, selectedPages = 4)) {
            Result.success(Unit)
        }
        assertEquals(4, journal.progressOf("k")!!.pagesPerCopy)
    }

    @Test fun `a submission without needs records no plan`() = runBlocking {
        val journal = journal()
        journal.runJournaled("k", "p") { Result.success(Unit) }
        assertNull(journal.progressOf("k"))
    }

    @Test fun `a second attempt keeps the progress the first one recorded`() = runBlocking {
        val journal = journal()
        journal.begin("k", "p")
        journal.setPlan("k", 2, 3)
        journal.markSending("k")
        journal.recordUnitSubmitted("k", 1, 3)
        journal.markUncertain("k", "canceled while sending")
        val result = journal.runJournaled("k", "p", needs = RecordedJobNeeds(pages = 3, copies = 2)) {
            Result.success(Unit)
        }
        assertTrue(result.isSuccess)
        assertEquals(3, journal.progressOf("k")!!.lastSubmittedUnit)
        assertEquals(2, journal.progressOf("k")!!.copies)
    }

    @Test fun `a written copy records its pages and no copy outside the plan`() {
        val journal = journal()
        val key = accepted(journal, copies = 2, pagesPerCopy = 3)
        assertEquals(3, recordSubmittedCopy(journal, key, 1))
        assertEquals(3, journal.progressOf(key)!!.lastSubmittedUnit)
        assertEquals(0, recordSubmittedCopy(journal, key, 3))
        assertEquals(3, journal.progressOf(key)!!.lastSubmittedUnit)
        assertEquals(3, recordSubmittedCopy(journal, key, 2))
        assertEquals(6, journal.progressOf(key)!!.lastSubmittedUnit)
        assertEquals(6, journal.progressOf(key)!!.uncertainUnits)
    }

    @Test fun `a job with no plan records no submitted units`() {
        val journal = journal()
        journal.begin("k", "p")
        assertEquals(0, recordSubmittedCopy(journal, "k", 1))
        assertNull(journal.progressOf("k"))
    }

    @Test fun `the printer completing the job confirms every unit of the plan`() {
        val journal = journal()
        val key = accepted(journal, copies = 2, pagesPerCopy = 3)
        recordSubmittedCopy(journal, key, 1)
        assertTrue(recordJobConfirmed(journal, key))
        val progress = journal.progressOf(key)!!
        assertEquals(6, progress.lastConfirmedUnit)
        assertEquals(0, progress.remainingUnits)
        assertEquals(0, progress.uncertainUnits)
    }

    @Test fun `a completed answer from the printer confirms the plan units and the stage`() {
        val journal = journal()
        val key = accepted(journal, copies = 1, pagesPerCopy = 2)
        applyPrinterJournalEvidence(journal, key, JobStatus.PRINTING, false, "ipp:job-state=processing")
        applyPrinterJournalEvidence(journal, key, JobStatus.COMPLETED, true, "ipp:job-state=completed")
        assertEquals(2, journal.progressOf(key)!!.lastConfirmedUnit)
        assertEquals(CheckpointStage.COMPLETED, journal.get(key)?.stage)
    }

    @Test fun `an answer that is only an estimate confirms no units`() {
        val journal = journal()
        val key = accepted(journal, copies = 1, pagesPerCopy = 2)
        applyPrinterJournalEvidence(journal, key, JobStatus.PRINTING, false, "ipp:job-state=processing")
        applyPrinterJournalEvidence(journal, key, JobStatus.COMPLETED, false, "ipp:estimate")
        assertEquals(0, journal.progressOf(key)!!.lastConfirmedUnit)
        assertEquals(CheckpointStage.PRINTING, journal.get(key)?.stage)
    }

    @Test fun `a job with no plan confirms nothing`() {
        val journal = journal()
        journal.begin("k", "p")
        journal.markSending("k")
        journal.markAccepted("k")
        assertFalse(recordJobConfirmed(journal, "k"))
    }
}
