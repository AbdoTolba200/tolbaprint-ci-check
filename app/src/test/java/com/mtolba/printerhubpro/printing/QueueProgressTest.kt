package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Row 33.1 progress. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class QueueProgressTest {
    private val plan = JobProgress(copies = 2, pagesPerCopy = 5) // 10 units

    @Test
    fun `the printer's own figure wins and is marked as the printer's`() {
        val p = QueueProgress.of(40, plan.copy(lastConfirmedUnit = 10))
        assertEquals(40, p.percent)
        assertEquals(QueueProgress.Source.PRINTER, p.source)
    }

    @Test
    fun `without a printer figure only confirmed units count`() {
        val p = QueueProgress.of(null, plan.copy(lastSubmittedUnit = 10, lastAcceptedUnit = 10, lastConfirmedUnit = 3))
        assertEquals(30, p.percent)
        assertEquals(QueueProgress.Source.HOST_CONFIRMED, p.source)
    }

    @Test
    fun `submitted and accepted units alone are zero percent, never progress`() {
        val p = QueueProgress.of(null, plan.copy(lastSubmittedUnit = 10, lastAcceptedUnit = 10))
        assertEquals(0, p.percent)
        assertEquals(QueueProgress.Source.HOST_CONFIRMED, p.source)
    }

    @Test
    fun `no plan and no printer figure is unknown with no percent`() {
        val none = QueueProgress.of(null, JobProgress())
        assertNull(none.percent)
        assertEquals(QueueProgress.Source.UNKNOWN, none.source)
        assertFalse(none.known)
        assertNull(QueueProgress.of(null, null).percent)
    }

    @Test
    fun `an out of range printer figure is ignored and a confirmed overshoot is capped`() {
        assertEquals(QueueProgress.Source.UNKNOWN, QueueProgress.of(-1, null).source)
        assertEquals(QueueProgress.Source.UNKNOWN, QueueProgress.of(150, null).source)
        val capped = QueueProgress.of(-1, plan.copy(lastConfirmedUnit = 99))
        assertEquals(100, capped.percent)
        assertTrue(capped.known)
    }
}
