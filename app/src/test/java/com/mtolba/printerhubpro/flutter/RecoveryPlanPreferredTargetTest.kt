package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 50.45: the bridge answer says whether the plan honoured the printer the user picked, or refused it. */
class RecoveryPlanPreferredTargetTest {

    private fun plan(targetPrinterId: String?) = PrintRecoveryPlanner.Plan(
        jobId = "job-1",
        targetPrinterId = targetPrinterId,
        targetPrinterName = targetPrinterId?.let { "name-$it" },
        toResend = emptyList(),
        confirmed = emptyList(),
        unknown = emptyList(),
        copiesCompleted = 0,
        copiesUntouched = emptyList(),
        duplicateRisk = false,
        needsUserApproval = true,
        autoContinueAllowed = false,
        orderPreserved = true,
        evidenceLevel = PrintRecoveryPlanner.EvidenceLevel.JOB,
        evidenceStale = false,
        mismatches = emptyList(),
        reasons = emptyList(),
        audit = emptyList(),
        idempotencyKeys = emptyList()
    )

    @Test
    fun noPreferenceLeavesTheAnswerExactlyAsItWas() {
        val answer = RecoveryPlanPayload.of(plan("prn-2"), emptyList())
        assertFalse(answer.containsKey("preferredTargetPrinterId"))
        assertFalse(answer.containsKey("preferredTargetUsed"))
        assertFalse(answer.containsKey("preferredTargetRefused"))
        assertEquals(true, answer["ok"])
    }

    @Test
    fun blankPreferenceIsTreatedAsNoPreference() {
        val answer = RecoveryPlanPayload.of(plan("prn-2"), emptyList(), preferredTargetPrinterId = "  ")
        assertFalse(answer.containsKey("preferredTargetPrinterId"))
    }

    @Test
    fun honouredPreferenceIsEchoedAndMarkedUsed() {
        val answer = RecoveryPlanPayload.of(plan("prn-2"), emptyList(), preferredTargetPrinterId = "prn-2")
        assertEquals("prn-2", answer["preferredTargetPrinterId"])
        assertEquals(true, answer["preferredTargetUsed"])
        assertEquals(false, answer["preferredTargetRefused"])
    }

    @Test
    fun unmetPreferenceIsMarkedRefusedAndNoTargetIsShown() {
        val answer = RecoveryPlanPayload.of(plan(null), emptyList(), preferredTargetPrinterId = "prn-gone")
        assertEquals("prn-gone", answer["preferredTargetPrinterId"])
        assertEquals(false, answer["preferredTargetUsed"])
        assertEquals(true, answer["preferredTargetRefused"])
        @Suppress("UNCHECKED_CAST")
        val planMap = answer["plan"] as Map<String, Any?>
        assertNull(planMap["targetPrinterId"])
    }

    @Test
    fun aTargetHeDidNotPickIsReportedAsRefusedNotAsUsed() {
        // The failure mode this guards: a plan that lands on some other printer and shows it as if he had picked it.
        val answer = RecoveryPlanPayload.of(plan("prn-somewhere-else"), emptyList(), preferredTargetPrinterId = "prn-2")
        assertEquals(false, answer["preferredTargetUsed"])
        assertEquals(true, answer["preferredTargetRefused"])
    }

    @Test
    fun noPlanAtAllStaysNoRecoveryPlanWithThePreferenceEchoed() {
        val answer = RecoveryPlanPayload.of(null, listOf("journal only"), preferredTargetPrinterId = "prn-2")
        assertEquals(false, answer["ok"])
        assertEquals("NO_RECOVERY_PLAN", answer["error"])
        assertEquals("prn-2", answer["preferredTargetPrinterId"])
        // There is no plan to have refused the printer; the card says there is no plan instead.
        assertEquals(false, answer["preferredTargetRefused"])
    }
}
