package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.JobStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for IppJobStateMapper: RFC 8011 job-state -> truthful in-app job state.
 */
class IppJobStateMapperTest {

    @Test
    fun pendingStatesMapToQueuedAndAreNotTerminal() {
        for (state in listOf(3, 4)) {
            val mapped = IppJobStateMapper.map(
                ippJobState = state,
                previousProgress = 5,
                impressionsCompleted = null,
                expectedImpressions = 3
            )!!
            assertEquals(JobStatus.QUEUED, mapped.state)
            assertFalse(mapped.terminal)
            assertFalse(mapped.truthfulEstimate)
        }
    }

    @Test
    fun processingMapsToPrintingWithPrinterReportedProgress() {
        val mapped = IppJobStateMapper.map(
            ippJobState = 5,
            previousProgress = 20,
            impressionsCompleted = 3,
            expectedImpressions = 10
        )!!
        assertEquals(JobStatus.PRINTING, mapped.state)
        assertEquals(30, mapped.progressPercent)
        assertFalse(mapped.terminal)
        assertTrue(mapped.message.contains("3"))
    }

    @Test
    fun processingWithoutImpressionDataKeepsBoundedPreviousProgress() {
        val mapped = IppJobStateMapper.map(
            ippJobState = 5,
            previousProgress = 40,
            impressionsCompleted = null,
            expectedImpressions = 10
        )!!
        assertEquals(40, mapped.progressPercent)

        val low = IppJobStateMapper.map(5, 0, null, 10)!!
        assertEquals(10, low.progressPercent)

        val capped = IppJobStateMapper.map(5, 99, 0, 10)!!
        assertEquals(95, capped.progressPercent)
    }

    @Test
    fun processingProgressNeverReachesHundredBeforeCompletion() {
        val mapped = IppJobStateMapper.map(
            ippJobState = 5,
            previousProgress = 10,
            impressionsCompleted = 10,
            expectedImpressions = 10
        )!!
        assertEquals(99, mapped.progressPercent)
    }

    @Test
    fun processingStoppedMapsToPrintingWithWarningMessage() {
        val mapped = IppJobStateMapper.map(
            ippJobState = 6,
            previousProgress = 45,
            impressionsCompleted = null,
            expectedImpressions = 10
        )!!
        assertEquals(JobStatus.PRINTING, mapped.state)
        assertEquals(45, mapped.progressPercent)
        assertFalse(mapped.terminal)
        assertTrue(mapped.message.contains("أوقفت الطابعة"))
    }

    @Test
    fun terminalStatesMapCorrectly() {
        val canceled = IppJobStateMapper.map(7, 50, null, 10)!!
        assertEquals(JobStatus.CANCELED, canceled.state)
        assertTrue(canceled.terminal)

        val aborted = IppJobStateMapper.map(8, 50, null, 10)!!
        assertEquals(JobStatus.FAILED, aborted.state)
        assertTrue(aborted.terminal)

        val completed = IppJobStateMapper.map(9, 50, null, 10)!!
        assertEquals(JobStatus.COMPLETED, completed.state)
        assertEquals(100, completed.progressPercent)
        assertTrue(completed.terminal)
    }

    @Test
    fun unknownJobStateReturnsNullSoCallerKeepsLastTruthfulState() {
        assertNull(IppJobStateMapper.map(-1, 40, null, 10))
        assertNull(IppJobStateMapper.map(0, 40, null, 10))
        assertNull(IppJobStateMapper.map(42, 40, null, 10))
    }

    @Test
    fun jobStateNameCoversRfc8011Values() {
        assertEquals("pending", IppJobStateMapper.jobStateName(3))
        assertEquals("pending-held", IppJobStateMapper.jobStateName(4))
        assertEquals("processing", IppJobStateMapper.jobStateName(5))
        assertEquals("processing-stopped", IppJobStateMapper.jobStateName(6))
        assertEquals("canceled", IppJobStateMapper.jobStateName(7))
        assertEquals("aborted", IppJobStateMapper.jobStateName(8))
        assertEquals("completed", IppJobStateMapper.jobStateName(9))
        assertEquals("unknown", IppJobStateMapper.jobStateName(99))
    }

    @Test
    fun impressionsProgressDivisionIsGuarded() {
        assertEquals(10, IppJobStateMapper.progressFromImpressions(0, null, 10))
        assertEquals(10, IppJobStateMapper.progressFromImpressions(0, 0, 10))
        assertEquals(10, IppJobStateMapper.progressFromImpressions(0, 3, 0))
        assertEquals(50, IppJobStateMapper.progressFromImpressions(0, 5, 10))
    }
}
