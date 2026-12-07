package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.JobStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.7, proved through the function production calls rather than through the journal alone.
 *
 * The reach: applyPrinterJournalEvidence (PrinterJournalEvidence.kt:23) is called at
 * PrinterRepository.kt:3907 inside recordJournalFromPrinter (:3895, called at :3866) with the
 * printer's own journal answer, and it is the only production writer of the three watermarks
 * (PrinterJournalEvidence.kt:116-118 through recordUnitSubmitted / Accepted / Confirmed).
 *
 * What this does NOT cover: a real printer. The evidence string is a stand-in for the printer's
 * terminal answer; that the answer reaches this function from a device is the emulator's job, not
 * this test's. It also does not prove the three watermarks are shown differently in the UI.
 */
class Row34_7WatermarkReachTest {

    // The clock is the second parameter, not the last one: a trailing lambda would bind to
    // maxEntries: Int. Every other journal test in this tree passes it in parentheses.
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })

    /**
     * Mutation that must make it fail: in applyPrinterJournalEvidence, delete the
     * `recordJobConfirmed(journal, submissionKey)` call (:46) - the confirmed watermark stays 0 and
     * the three assertions go red. Deleting the `markCompletedConfirmed` call instead leaves the
     * watermarks but the stage assertion at the end would not catch it, which is why the assertions
     * here are on the watermarks and not on the stage.
     */
    @Test
    fun thePrintersCompletionConfirmsEveryUnitOfThePlan() {
        val j = journal()
        j.begin("k", "p1")
        assertTrue(j.setPlan("k", copies = 3, pagesPerCopy = 4))
        // The stage the printer's status answer arrives on: a job is ACCEPTED once a transport has
        // sent it, and markPrinting only moves from there (JobCheckpointJournal.kt:536). Asking for
        // PRINTING out of PREPARED is refused, which is the behaviour, not a gap in this test.
        assertTrue(j.markSending("k"))
        assertTrue(j.markAccepted("k"))

        // Still printing: nothing is confirmed, because the printer has not said the job is done.
        assertTrue(applyPrinterJournalEvidence(j, "k", JobStatus.PRINTING, confirmedComplete = false, evidence = "printing"))
        assertEquals(0, j.progressOf("k")!!.lastConfirmedUnit)

        // The printer's terminal answer confirms the whole plan, all three watermarks.
        assertTrue(applyPrinterJournalEvidence(j, "k", JobStatus.COMPLETED, confirmedComplete = true, evidence = "printer said done"))
        val p = j.progressOf("k")!!
        assertEquals(12, p.lastSubmittedUnit)
        assertEquals(12, p.lastAcceptedUnit)
        assertEquals(12, p.lastConfirmedUnit)
    }

    /**
     * The other half of the row: the three marks are separate, and a late report never moves one
     * backwards. Mutation: change recordUnitConfirmed to assign instead of keeping the maximum
     * (JobCheckpointJournal.kt:600, the maxOf at :602) and the second assertion goes red.
     */
    @Test
    fun theThreeMarksAreSeparateAndNeverMoveBackwards() {
        val j = journal()
        j.begin("k", "p1")
        assertTrue(j.setPlan("k", copies = 2, pagesPerCopy = 3))

        assertTrue(j.recordUnitSubmitted("k", 2, 2))   // unit 5
        assertTrue(j.recordUnitAccepted("k", 1, 2))    // unit 2
        assertTrue(j.recordUnitConfirmed("k", 1, 3))   // unit 3
        var p = j.progressOf("k")!!
        assertEquals(5, p.lastSubmittedUnit)
        assertEquals(2, p.lastAcceptedUnit)
        assertEquals(3, p.lastConfirmedUnit)

        // Older reports arrive late: none of the three may come down.
        j.recordUnitSubmitted("k", 1, 1)
        j.recordUnitAccepted("k", 1, 1)
        j.recordUnitConfirmed("k", 1, 1)
        p = j.progressOf("k")!!
        assertEquals(5, p.lastSubmittedUnit)
        assertEquals(2, p.lastAcceptedUnit)
        assertEquals(3, p.lastConfirmedUnit)
    }
}
