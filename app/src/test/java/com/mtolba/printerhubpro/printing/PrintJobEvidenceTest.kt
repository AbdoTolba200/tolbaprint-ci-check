package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 34.14: what the app and the printer each say about a stopped job, collected into one set of
 * unit states, with every gap named. Nothing here sends a print.
 */
class PrintJobEvidenceTest {

    private fun confirmedIndexes(intake: PrintRecoveryPlanner.EvidenceIntake): List<Int> =
        intake.units.filter { it.state == PrintRecoveryPlanner.UnitState.CONFIRMED }
            .map { it.key.sequenceIndex }
            .sorted()

    private fun stateOf(intake: PrintRecoveryPlanner.EvidenceIntake, index: Int): PrintRecoveryPlanner.UnitState =
        intake.units.first { it.key.sequenceIndex == index }.state

    @Test
    fun `without the printer the app's own record is all there is, and it says so`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 2
        )
        assertEquals(listOf("journal"), intake.sources)
        assertEquals(listOf(0, 1), confirmedIndexes(intake))
        assertTrue(intake.gaps.any { it.contains("الطابعة") })
        assertTrue(intake.originalMayStillBeRunning)
        assertEquals(PrintRecoveryPlanner.EvidenceLevel.PAGE, intake.level)
    }

    @Test
    fun `a completed job with a count confirms exactly those units`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 2,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.COMPLETED,
                completedUnits = 4,
                reportedAtMs = 1_000L
            )
        )
        assertEquals(listOf(0, 1, 2, 3), confirmedIndexes(intake))
        assertEquals(PrintRecoveryPlanner.EvidenceLevel.PAGE, intake.level)
        assertFalse(intake.originalMayStillBeRunning)
        assertEquals(listOf("journal", "printer"), intake.sources)
        assertEquals(1_000L, intake.units.first().updatedAtMs)
        assertTrue(intake.units.first().evidence.startsWith("printer:completed:unit="))
    }

    @Test
    fun `a completed job with no count is job level evidence, not page level`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 2,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.COMPLETED
            )
        )
        assertEquals(listOf(0, 1, 2, 3), confirmedIndexes(intake))
        assertEquals(PrintRecoveryPlanner.EvidenceLevel.JOB, intake.level)
        assertFalse(intake.originalMayStillBeRunning)
    }

    @Test
    fun `a running job is running and its count still counts`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 0,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.PROCESSING,
                completedUnits = 2
            )
        )
        assertTrue(intake.originalMayStillBeRunning)
        assertEquals(listOf(0, 1), confirmedIndexes(intake))
        assertEquals(PrintRecoveryPlanner.EvidenceLevel.PAGE, intake.level)
        assertFalse(intake.gaps.any { it.contains("لم تبلّغ بعدد") })
    }

    @Test
    fun `a running job with no count says the count is missing`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 0,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.PROCESSING
            )
        )
        assertTrue(intake.originalMayStillBeRunning)
        assertTrue(intake.gaps.any { it.contains("لم تبلّغ بعدد الوحدات") })
        assertEquals(emptyList<Int>(), confirmedIndexes(intake))
    }

    @Test
    fun `a cancelled job confirms what it reported and leaves the rest unknown`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 2,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.CANCELED,
                completedUnits = 3
            )
        )
        assertEquals(listOf(0, 1, 2), confirmedIndexes(intake))
        assertEquals(PrintRecoveryPlanner.UnitState.UNKNOWN, stateOf(intake, 3))
        assertFalse(intake.originalMayStillBeRunning)
    }

    @Test
    fun `a job the printer no longer lists is not treated as completed`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 2,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.NOT_LISTED
            )
        )
        assertEquals(listOf(0, 1), confirmedIndexes(intake))
        assertEquals(PrintRecoveryPlanner.UnitState.UNKNOWN, stateOf(intake, 3))
        assertTrue(intake.gaps.any { it.contains("لم تعد مدرجة") })
        // The old assertion treated absence from a listing as proof of a stop. It asserted the bug.
        assertTrue(intake.originalMayStillBeRunning)
    }

    @Test
    fun `an unreadable job state leaves the app's record standing and keeps the risk`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 3,
            lastConfirmedUnit = 2,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.UNKNOWN
            )
        )
        assertEquals(listOf(0, 1), confirmedIndexes(intake))
        assertTrue(intake.originalMayStillBeRunning)
        assertTrue(intake.gaps.any { it.contains("لم أستطع قراءة حالة المهمة") })
    }

    @Test
    fun `a count larger than the job is capped and reported`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 2,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.COMPLETED,
                completedUnits = 9
            )
        )
        assertEquals(listOf(0, 1, 2, 3), confirmedIndexes(intake))
        assertTrue(intake.gaps.any { it.contains("أكثر من وحدات المهمة") })
    }

    @Test
    fun `a printer count below the app's own confirmation never lowers it`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 1,
            pagesPerCopy = 4,
            lastSubmittedUnit = 4,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 2,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.CANCELED,
                completedUnits = 1
            )
        )
        assertEquals(listOf(0, 1), confirmedIndexes(intake))
        assertTrue(intake.gaps.any { it.contains("أبقي المؤكد كما هو") })
    }

    @Test
    fun `a completed job with an unknown unit count claims no unit`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 0,
            pagesPerCopy = 0,
            lastSubmittedUnit = 0,
            lastAcceptedUnit = 0,
            lastConfirmedUnit = 0,
            printer = PrintRecoveryPlanner.PrinterJobReport(
                state = PrintRecoveryPlanner.ReportedJobState.COMPLETED,
                completedUnits = 3
            )
        )
        assertEquals(1, intake.units.size)
        assertEquals(PrintRecoveryPlanner.UnitState.UNKNOWN, intake.units.single().state)
        assertEquals(PrintRecoveryPlanner.EvidenceLevel.NONE, intake.level)
        assertTrue(intake.gaps.any { it.contains("عدد وحدات المهمة غير معروف") })
        assertTrue(intake.gaps.any { it.contains("لا أستطيع القول أي وحدة") })
    }
}
