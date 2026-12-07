package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 34.4 / 34.7 / 34.19: what recoveryPlanFor feeds the planner. The repository method itself needs Room and is not
 * covered here; this pins the evidence step it uses. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row34RecoveryPlanFromJournalTest {
    @Test fun onlyConfirmedUnitsAreConfirmedAndInFlightOnesAreUnknown() {
        val intake = PrintRecoveryPlanner.collectEvidence(copies = 1, pagesPerCopy = 6, lastSubmittedUnit = 5, lastAcceptedUnit = 4, lastConfirmedUnit = 2, printer = null, originJobId = "k")
        val states = intake.units.map { it.state }
        assertEquals(List(2) { PrintRecoveryPlanner.UnitState.CONFIRMED } + List(3) { PrintRecoveryPlanner.UnitState.UNKNOWN } + PrintRecoveryPlanner.UnitState.NOT_STARTED, states)
        assertTrue(intake.originalMayStillBeRunning)
        assertTrue(intake.gaps.isNotEmpty())
        assertTrue(intake.units.all { it.originJobId == "k" })
    }

    @Test fun anUnknownPlanClaimsNothing() {
        val intake = PrintRecoveryPlanner.collectEvidence(0, 0, 0, 0, 0, null, "k")
        assertEquals(1, intake.units.size)
        assertEquals(PrintRecoveryPlanner.UnitState.UNKNOWN, intake.units.single().state)
    }
}
