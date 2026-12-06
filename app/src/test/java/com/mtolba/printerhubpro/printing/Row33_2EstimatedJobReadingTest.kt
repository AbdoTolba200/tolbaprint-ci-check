package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.JobTrackingEngine
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Row 33.2: a job carrying an estimate is read as an estimate, and a printer report that carries no
 * estimate is still read as the printer's own report.
 *
 * What the named line supports, read at mirror head 6794b09: JobStateModel.read
 * (JobStateModel.kt:34-59) derives a ConfirmationLevel from lifecycle + statusSource + truthfulEstimate,
 * and it answers ESTIMATED for a known phase whose state carries the estimate flag, and for a state the
 * engine sourced as ESTIMATED. It answers PRINTER_REPORTED only when the printer reported and no
 * estimate is attached. That is the "rendered as an estimate" half of the sentence.
 *
 * The "never as actual elapsed time" half is not decided here: this reading carries no duration, so
 * nothing in it can render elapsed time as actual. The producer of the number is
 * PrinterRepository.estimateLiveJob (PrinterRepository.kt:3793-3830), which derives progress from
 * elapsed time and marks it truthfulEstimate = true, which is what makes this reading ESTIMATED.
 *
 * Nothing in the tree asserted ConfirmationLevel.ESTIMATED before this file.
 */
class Row33_2EstimatedJobReadingTest {

    /**
     * Fails at the confirmation table in JobStateModel.read (JobStateModel.kt:52-59) if the estimate
     * flag stops producing ESTIMATED: the first case would fall to NONE, and the second would report the
     * elapsed-time estimate as the printer's own reading.
     */
    @Test
    fun `a job carrying an estimate is read as an estimate`() {
        val fromEstimatedSource = JobStateModel.read(
            lifecycle = "PRINTING",
            statusSource = JobTrackingEngine.SOURCE_ESTIMATED,
            truthfulEstimate = true
        )
        assertEquals(JobPhase.PRINTING, fromEstimatedSource.phase)
        assertEquals(ConfirmationLevel.ESTIMATED, fromEstimatedSource.confirmation)

        val printerStateWithEstimate = JobStateModel.read(
            lifecycle = "PRINTING",
            statusSource = JobTrackingEngine.SOURCE_PRINTER,
            truthfulEstimate = true
        )
        assertEquals(ConfirmationLevel.ESTIMATED, printerStateWithEstimate.confirmation)
    }

    /**
     * The negative: without the estimate flag, a printer report stays the printer's own reading. Without
     * this, a reading that answered ESTIMATED for everything would pass the test above.
     */
    @Test
    fun `a printer report without an estimate stays a printer report`() {
        val reading = JobStateModel.read(
            lifecycle = "PRINTING",
            statusSource = JobTrackingEngine.SOURCE_PRINTER,
            truthfulEstimate = false
        )
        assertEquals(ConfirmationLevel.PRINTER_REPORTED, reading.confirmation)
    }
}
