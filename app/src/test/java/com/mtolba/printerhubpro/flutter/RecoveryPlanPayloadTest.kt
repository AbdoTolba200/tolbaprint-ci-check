package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.EvidenceLevel
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Mismatch
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitKey
import com.mtolba.printerhubpro.printing.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RecoveryPlanPayloadTest {
    private val plan = Plan(
        jobId = "K", targetPrinterId = null, targetPrinterName = null,
        toResend = listOf(UnitKey(0, 1, 1)), confirmed = listOf(UnitKey(0, 0, 0)), unknown = listOf(UnitKey(1, 0, 2, 2)),
        copiesCompleted = 0, copiesUntouched = listOf(2), duplicateRisk = true, needsUserApproval = true,
        autoContinueAllowed = false, orderPreserved = true, evidenceLevel = EvidenceLevel.JOB, evidenceStale = false,
        mismatches = listOf(Mismatch("duplex", "on", "off", true)),
        reasons = listOf(Reason("R", "نص", null)), audit = listOf("a"), idempotencyKeys = listOf("K:0:1:1"),
        evidenceSources = listOf("journal", "printer")
    )

    @Test fun everyPlanFieldIsPassedThrough() {
        val r = RecoveryPlanPayload.of(plan, listOf("gap"))
        assertEquals(true, r["ok"])
        assertEquals(listOf("gap"), r["evidenceGaps"])
        val m = r["plan"] as Map<*, *>
        assertEquals(
            setOf("jobId", "originalPrinterId", "targetPrinterId", "targetPrinterName", "toResend", "confirmed", "unknown", "copiesCompleted",
                "copiesUntouched", "duplicateRisk", "needsUserApproval", "autoContinueAllowed", "orderPreserved",
                "evidenceLevel", "evidenceStale", "mismatches", "reasons", "audit", "idempotencyKeys", "evidenceSources",
                "collate", "duplex", "flipEdge", "paperSizes"), m.keys
        )
        // 34.11: the four settings the plan says it preserves. This fixture sets none of them, so they arrive as
        // their defaults - and the defaults are the point: collate and flipEdge are null because the job did not
        // say, which is not the same as "no"; duplex is false, the value the planner's own unit count used;
        // paperSizes is empty because the job named none.
        assertEquals(null, m["collate"])
        assertEquals(false, m["duplex"])
        assertEquals(null, m["flipEdge"])
        assertEquals(emptyList<String>(), m["paperSizes"])
        assertEquals(null, m["targetPrinterId"])
        assertEquals("JOB", m["evidenceLevel"])
        assertEquals(listOf(mapOf("copyIndex" to 0, "pageIndex" to 1, "sequenceIndex" to 1, "side" to 1, "stableKey" to "K:0:1:1")), m["toResend"])
        assertEquals("K:1:0:2", ((m["unknown"] as List<*>)[0] as Map<*, *>)["stableKey"])
        assertEquals(listOf(mapOf("setting" to "duplex", "original" to "on", "replacement" to "off", "material" to true)), m["mismatches"])
        assertEquals(listOf(mapOf("code" to "R", "textAr" to "نص", "source" to null)), m["reasons"])
        assertEquals(true, m["duplicateRisk"]); assertEquals(true, m["needsUserApproval"])
        assertEquals("the sources the planner recorded reach the bridge", listOf("journal", "printer"), m["evidenceSources"])
    }

    @Test fun noPlanIsNotOkAndHasNoPlanKeyButKeepsGaps() {
        val r = RecoveryPlanPayload.of(null, listOf("The job is not in the journal."))
        assertEquals(false, r["ok"])
        assertEquals("NO_RECOVERY_PLAN", r["error"])
        assertFalse(r.containsKey("plan"))
        assertEquals(listOf("The job is not in the journal."), r["evidenceGaps"])
    }
}
