package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.7: "separate Last Submitted, Last Accepted, Last Confirmed Completed".
 *
 * The journal already had tests that a submission advances the submitted watermark
 * (JournalProgressWiringTest), that a confirmation never moves backwards (JobResumeProgressTest), and
 * that all three survive a new process (Row34And38RecoveryRowsTest). None of them isolated an
 * accepted unit: Row34And38RecoveryRowsTest records submit, accept and confirm for the same unit, so it
 * passes whether or not accepting also advanced the confirmed watermark.
 *
 * This test accepts a unit and asserts the confirmed watermark is still zero, which is the clause.
 */
class Row34_7WatermarkSeparationTest {

    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })

    /**
     * Fails at recordUnitAccepted (JobCheckpointJournal.kt:584-588) if it starts writing
     * lastConfirmedUnit, and at the uncertainUnits definition (JobCheckpointJournal.kt:73) if that
     * count starts reading the accepted watermark instead of the submitted one. It also fails at
     * recordUnitAccepted if acceptance stops being recorded at all (lastAcceptedUnit would stay 0).
     */
    @Test
    fun `submitting and accepting a unit never advance the confirmed watermark`() {
        val journal = journal()
        journal.begin("k", "p1")
        assertTrue("the plan is two copies of two pages: units 1..4", journal.setPlan("k", copies = 2, pagesPerCopy = 2))
        journal.markSending("k")

        assertTrue(journal.recordUnitSubmitted("k", copyIndex = 2, pageIndex = 1)) // unit 3
        assertTrue(journal.recordUnitAccepted("k", copyIndex = 2, pageIndex = 1))  // unit 3

        val afterAccept = journal.progressOf("k")!!
        assertEquals("the transport wrote unit 3", 3, afterAccept.lastSubmittedUnit)
        assertEquals("the printer acknowledged unit 3", 3, afterAccept.lastAcceptedUnit)
        assertEquals("acceptance is not confirmation", 0, afterAccept.lastConfirmedUnit)
        assertEquals("submitted but unconfirmed stays uncertain", 3, afterAccept.uncertainUnits)
        assertTrue(afterAccept.uncertainUnits > 0)
        assertEquals("nothing is confirmed, so every unit still remains", 4, afterAccept.remainingUnits)

        assertTrue(journal.recordUnitConfirmed("k", copyIndex = 1, pageIndex = 1)) // unit 1
        val afterFirstConfirmation = journal.progressOf("k")!!
        assertEquals(1, afterFirstConfirmation.lastConfirmedUnit)
        assertEquals(3, afterFirstConfirmation.lastSubmittedUnit)
        assertEquals("units 2 and 3 are still unconfirmed", 2, afterFirstConfirmation.uncertainUnits)
        assertTrue(afterFirstConfirmation.uncertainUnits > 0)

        assertTrue(journal.recordUnitConfirmed("k", copyIndex = 2, pageIndex = 1)) // unit 3
        val afterConfirmation = journal.progressOf("k")!!
        assertEquals(3, afterConfirmation.lastConfirmedUnit)
        assertEquals("nothing submitted is left unconfirmed", 0, afterConfirmation.uncertainUnits)
        assertEquals(1, afterConfirmation.remainingUnits)
    }
}
