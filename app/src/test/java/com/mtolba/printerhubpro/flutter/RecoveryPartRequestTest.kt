package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.PrintRecoveryAudit.Approval
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.EvidenceLevel
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryPartRequestTest {
    private val plan = Plan("K", "p", "P", emptyList(), emptyList(), emptyList(), 0, emptyList(), false, true,
        false, true, EvidenceLevel.JOB, false, emptyList(), emptyList(), emptyList(), emptyList())

    private class Calls { var plan = 0; var part = 0; var start = 0; var approval: Approval? = null }

    private fun go(text: String?, p: Plan? = plan, part: Result<String> = Result.success("part"),
                   start: Result<Unit> = Result.success(Unit), c: Calls = Calls()) = runBlocking {
        RecoveryPartRequest.run(text,
            { c.plan++; p },
            { c.part++; part },
            { _, a, _ -> c.start++; c.approval = a; start },
            { (it as? CodeError)?.code })
    }

    private class CodeError(val code: String, m: String) : Exception(m)

    @Test fun onlyExactGrantedSends() {
        for (t in listOf(null, "", "granted", "DECLINED", "NOT_ASKED", "yes")) {
            val c = Calls()
            val r = go(t, c = c)
            assertEquals(false, r["ok"]); assertEquals("APPROVAL_NOT_GRANTED", r["code"])
            assertEquals(0, c.plan + c.part + c.start)
        }
    }

    @Test fun grantedBuildsPlanThenPartThenStartsWithGranted() {
        val c = Calls()
        assertEquals(mapOf("ok" to true), go("GRANTED", c = c))
        assertEquals(listOf(1, 1, 1), listOf(c.plan, c.part, c.start))
        assertEquals(Approval.GRANTED, c.approval)
    }

    @Test fun noPlanRefusesWithoutBuildingOrSending() {
        val c = Calls()
        val r = go("GRANTED", p = null, c = c)
        assertEquals("NO_RECOVERY_PLAN", r["code"]); assertEquals(false, r["ok"])
        assertEquals(0, c.part + c.start)
    }

    @Test fun partPlanRefusalCarriesCodeAndMessageAndNothingStarts() {
        val c = Calls()
        val r = go("GRANTED", part = Result.failure(CodeError("SOURCE_FILE_GONE", "gone")), c = c)
        assertEquals(mapOf("ok" to false, "code" to "SOURCE_FILE_GONE", "message" to "gone"), r)
        assertEquals(0, c.start)
    }

    @Test fun startRefusalAndUnknownFailureMapped() {
        assertEquals("GROUP_CONFLICT", go("GRANTED", start = Result.failure(CodeError("GROUP_CONFLICT", "x")))["code"])
        assertEquals("START_FAILED", go("GRANTED", start = Result.failure(RuntimeException("boom")))["code"])
    }
}
