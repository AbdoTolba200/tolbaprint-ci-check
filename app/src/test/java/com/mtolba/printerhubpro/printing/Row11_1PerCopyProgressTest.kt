package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 11.1: the job centre reads a job per copy, not as one counter.
 *
 * The record has been per copy and per page since 34.2; nothing read it that way, so a job whose third
 * copy jammed showed as one failed job. These tests pin the reading, and the two silences it keeps
 * apart: a copy that was planned and never submitted is a fact, a record with no plan says nothing at
 * all and returns no copies - never a list of zeros that would read as "this copy printed nothing".
 */
class Row11_1PerCopyProgressTest {

    private fun progress(
        copies: Int,
        pagesPerCopy: Int,
        submitted: Int = 0,
        accepted: Int = 0,
        confirmed: Int = 0
    ) = JobProgress(
        copies = copies,
        pagesPerCopy = pagesPerCopy,
        lastSubmittedUnit = submitted,
        lastAcceptedUnit = accepted,
        lastConfirmedUnit = confirmed
    )

    // The sentence this row exists for: copies 1-2 confirmed, copy 3 stopped at page 4.
    @Test
    fun `a third copy that jammed at page four is visible as itself`() {
        val reading = PerCopyProgress.of(progress(copies = 3, pagesPerCopy = 5, submitted = 14, confirmed = 13))
        assertEquals(3, reading.copies.size)
        assertEquals(2, reading.confirmedCopies)
        assertTrue(reading.anyStopped)

        val third = reading.copies[2]
        assertEquals(PerCopyProgress.CopyState.IN_FLIGHT, third.state)
        assertEquals(3, third.confirmedPages)
        assertEquals(1, third.unknownPages)
        assertEquals(4, third.stoppedAtPage)
        assertEquals(5, third.pages)

        assertNull(reading.copies[0].stoppedAtPage)
        assertEquals(PerCopyProgress.CopyState.CONFIRMED, reading.copies[0].state)
    }

    @Test
    fun `a record with no plan says nothing per copy instead of zero`() {
        val reading = PerCopyProgress.of(JobProgress())
        assertFalse(reading.planRecorded)
        assertTrue("no copies may be invented for a plan nobody recorded", reading.copies.isEmpty())
        assertEquals(0, reading.confirmedCopies)
        assertFalse(reading.anyStopped)

        // The same for a record that names copies but no pages: it cannot describe work either.
        assertFalse(PerCopyProgress.of(progress(copies = 3, pagesPerCopy = 0)).planRecorded)
    }

    @Test
    fun `a planned copy nothing was submitted for is not started, which is a fact`() {
        val reading = PerCopyProgress.of(progress(copies = 2, pagesPerCopy = 5))
        assertTrue(reading.planRecorded)
        assertEquals(listOf(1, 2), reading.untouchedCopies)
        assertEquals(0, reading.confirmedCopies)
        assertFalse(reading.anyStopped)
        assertTrue(reading.copies.all { it.notStartedPages == 5 })
    }

    @Test
    fun `a copy handed over with nothing confirmed stopped at its first page`() {
        val reading = PerCopyProgress.of(progress(copies = 1, pagesPerCopy = 5, submitted = 2))
        val only = reading.copies.single()
        assertEquals(PerCopyProgress.CopyState.IN_FLIGHT, only.state)
        assertEquals(0, only.confirmedPages)
        assertEquals(2, only.unknownPages)
        assertEquals(1, only.stoppedAtPage)
    }

    @Test
    fun `a single confirmed copy carries no stop page`() {
        val reading = PerCopyProgress.of(progress(copies = 1, pagesPerCopy = 5, submitted = 5, confirmed = 5))
        val only = reading.copies.single()
        assertEquals(PerCopyProgress.CopyState.CONFIRMED, only.state)
        assertEquals(5, only.confirmedPages)
        assertNull(only.stoppedAtPage)
        assertEquals(1, reading.confirmedCopies)
    }

    @Test
    fun `every page of the plan is counted once and no count exceeds its copy`() {
        val reading = PerCopyProgress.of(progress(copies = 4, pagesPerCopy = 3, submitted = 7, accepted = 5, confirmed = 4))
        for (copy in reading.copies) {
            assertEquals(copy.pages, copy.confirmedPages + copy.unknownPages + copy.notStartedPages)
            assertTrue(copy.confirmedPages <= copy.pages)
        }
        assertEquals(12, reading.copies.sumOf { it.pages })
    }

    // The surface half: what the job centre says about each copy.
    @Test
    fun `the job centre says a record with no plan is not recorded, never zero copies`() {
        val lines = JobCentre.copyProgressLines(PerCopyProgress.of(JobProgress()))
        assertEquals(1, lines.size)
        assertFalse("a missing plan must not read as a recorded value", lines.single().recorded)
        assertFalse(lines.single().value.contains("0"))
    }

    @Test
    fun `the job centre names the page the third copy stopped at`() {
        val lines = JobCentre.copyProgressLines(
            PerCopyProgress.of(progress(copies = 3, pagesPerCopy = 5, submitted = 14, confirmed = 13))
        )
        assertEquals(3, lines.size)
        assertEquals("النسخة 3 من 3", lines[2].label)
        assertTrue("expected the stop page in: ${lines[2].value}", lines[2].value.contains("4"))
        assertTrue(lines[2].value.contains("3"))
        assertTrue("every line here is a recorded fact", lines.all { it.recorded })
        assertTrue(lines[0].value.contains("5"))
    }
}
