package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 5.11: what a level reading is allowed to become.
 *
 * The two cases that matter are the ones that would otherwise look plausible on screen: a printer reporting
 * more than 100 used to be clamped to 100 and read as full, and a genuine 100 must still read as full.
 */
class ReportedLevelTest {

    @Test
    fun aReadingAboveHundredIsNotAReading() {
        assertEquals(ReportedLevel.NOT_REPORTED, ReportedLevel.percentOrNotReported(150))
        assertEquals(ReportedLevel.NOT_REPORTED, ReportedLevel.percentOrNotReported(101))
    }

    @Test
    fun aRealHundredStillReadsAsFull() {
        assertEquals(100, ReportedLevel.percentOrNotReported(100))
    }

    @Test
    fun aRealZeroStillReadsAsEmpty() {
        assertEquals(0, ReportedLevel.percentOrNotReported(0))
    }

    @Test
    fun theSentinelsStayNotReported() {
        assertEquals(ReportedLevel.NOT_REPORTED, ReportedLevel.percentOrNotReported(-1))
        assertEquals(ReportedLevel.NOT_REPORTED, ReportedLevel.percentOrNotReported(-3))
    }
}
