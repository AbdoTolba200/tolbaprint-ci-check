package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.flutter.RecoveryPlanPayload
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 34.21: the app never presents the idempotency key as proof that the printer did not print twice.
 *
 * Reach: PrintRecoveryPlanner.plan builds the reasons, RecoveryPlanPayload.planMap sends them to the screen
 * as code/textAr, and the recovery card shows them next to the plan it is asking the user to approve.
 *
 * What this does NOT cover: that a printer which does honour the key is told apart from one that does not.
 * The line says the same thing for both, because the app cannot know which one it is talking to.
 */
@RunWith(RobolectricTestRunner::class) // real org.json through the plan's audit helpers
@Config(sdk = [34])
class Row34_21KeyIsNotAGuaranteeTest {

    private fun units(jobId: String, pages: Int, stateOf: (Int) -> PrintRecoveryPlanner.UnitState) =
        (0 until pages).map { seq ->
            PrintRecoveryPlanner.UnitProgress(
                key = PrintRecoveryPlanner.UnitKey(copyIndex = 0, pageIndex = seq, sequenceIndex = seq),
                state = stateOf(seq),
                evidence = "ipp-job-state",
                originJobId = jobId
            )
        }

    private fun plan(stateOf: (Int) -> PrintRecoveryPlanner.UnitState) = PrintRecoveryPlanner.plan(
        jobId = "job-1",
        needs = JobNeeds(pages = 3),
        progress = units("job-1", pages = 3, stateOf = stateOf),
        originalPrinterId = "p1",
        originalMayStillBeRunning = false,
        candidates = emptyList()
    )

    private fun codes(plan: PrintRecoveryPlanner.Plan) = plan.reasons.map { it.code }

    /**
     * Mutation that must make it fail: delete the IDEMPOTENCY_KEY_NOT_A_GUARANTEE reason in
     * PrintRecoveryPlanner.plan. The plan then asks for a resend with no word about what the key does not prove.
     */
    @Test
    fun aPlanThatWillSendAgainSaysTheKeyIsNotThePrintersGuarantee() {
        val built = plan { seq -> if (seq == 0) PrintRecoveryPlanner.UnitState.CONFIRMED else PrintRecoveryPlanner.UnitState.NOT_STARTED }
        assertTrue(built.toResend.isNotEmpty())
        assertTrue(built.idempotencyKeys.isNotEmpty())
        assertTrue(codes(built).contains("IDEMPOTENCY_KEY_NOT_A_GUARANTEE"))
        val text = built.reasons.first { it.code == "IDEMPOTENCY_KEY_NOT_A_GUARANTEE" }.textAr
        // It says what the key does, that it does not guarantee the printer printed once, and who does decide that.
        assertTrue(text, text.contains("يمنع التطبيق من إرسال الصفحة نفسها مرتين"))
        assertTrue(text, text.contains("لا يضمن أن الطابعة لم تطبعها مرتين"))
        assertTrue(text, text.contains("البروتوكول والجهاز"))
        assertFalse(text, text.contains("مضمون"))
    }

    /** The same line reaches the screen: the bridge sends reasons as code/textAr and the card shows them. */
    @Test
    fun theBridgeSendsTheLineToTheScreen() {
        val built = plan { _ -> PrintRecoveryPlanner.UnitState.NOT_STARTED }
        @Suppress("UNCHECKED_CAST")
        val sent = RecoveryPlanPayload.planMap(built)["reasons"] as List<Map<String, Any?>>
        assertTrue(sent.any { it["code"] == "IDEMPOTENCY_KEY_NOT_A_GUARANTEE" })
        val line = sent.first { it["code"] == "IDEMPOTENCY_KEY_NOT_A_GUARANTEE" }
        assertTrue((line["textAr"] as String).contains("لا يضمن"))
    }

    /**
     * Nothing is going to be sent again, so there is nothing to warn about: a plan with every unit confirmed
     * must not carry the line. Mutation that must make it fail: adding the reason unconditionally.
     */
    @Test
    fun aPlanWithNothingToResendDoesNotCarryTheLine() {
        val built = plan { _ -> PrintRecoveryPlanner.UnitState.CONFIRMED }
        assertTrue(built.toResend.isEmpty())
        assertFalse(codes(built).contains("IDEMPOTENCY_KEY_NOT_A_GUARANTEE"))
    }
}
