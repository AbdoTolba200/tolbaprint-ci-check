package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test

class PrintRecoveryProducerBindingTest {
    @Test fun `journal units preserve their source job identity`() {
        val units = PrintRecoveryPlanner.fromJournalUnits(1, 3, 2, 2, 1, originJobId = "job-a")
        assertEquals(3, units.size)
        assertTrue(units.all { it.originJobId == "job-a" })
        assertEquals(PrintRecoveryPlanner.UnitState.CONFIRMED, units[0].state)
        assertEquals(PrintRecoveryPlanner.UnitState.UNKNOWN, units[1].state)
    }

    @Test fun `matching printer report preserves source job identity`() {
        val intake = PrintRecoveryPlanner.collectEvidence(1, 3, 3, 3, 0,
            PrintRecoveryPlanner.PrinterJobReport(PrintRecoveryPlanner.ReportedJobState.COMPLETED,
                originJobId = "job-a"), originJobId = "job-a")
        assertTrue(intake.units.all { it.originJobId == "job-a" })
        assertTrue(intake.units.all { it.state == PrintRecoveryPlanner.UnitState.CONFIRMED })
    }

    @Test fun `foreign printer report cannot confirm this jobs units`() {
        val intake = PrintRecoveryPlanner.collectEvidence(1, 3, 3, 3, 0,
            PrintRecoveryPlanner.PrinterJobReport(PrintRecoveryPlanner.ReportedJobState.COMPLETED,
                originJobId = "job-b"), originJobId = "job-a")
        assertTrue(intake.units.none { it.state == PrintRecoveryPlanner.UnitState.CONFIRMED })
        assertTrue(intake.originalMayStillBeRunning)
        assertTrue(intake.gaps.isNotEmpty())
        assertFalse("printer" in intake.sources)
    }

    @Test fun `unbound printer report cannot confirm a bound journal`() {
        val intake = PrintRecoveryPlanner.collectEvidence(1, 1, 1, 1, 0,
            PrintRecoveryPlanner.PrinterJobReport(PrintRecoveryPlanner.ReportedJobState.COMPLETED),
            originJobId = "job-a")
        assertEquals(PrintRecoveryPlanner.UnitState.UNKNOWN, intake.units.single().state)
        assertTrue(intake.originalMayStillBeRunning)
    }
}
