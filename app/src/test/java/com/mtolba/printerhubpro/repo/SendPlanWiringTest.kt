package com.mtolba.printerhubpro.repo

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 30.2 stage A, structural: every submission that goes through the guard must hand it the plan it is
 * about to send.
 *
 * This is a source-level test, and it says so rather than pretending otherwise. It cannot prove that a
 * send is refused when the plan changed - SendPlanRecheckTest proves the rule, and only a repo-level
 * harness could prove the behaviour end to end, which this app does not have. What it does prove is the
 * one thing a rule test cannot: that no call site quietly stops passing the plan, which is how the
 * recheck would go back to being skippable.
 */
class SendPlanWiringTest {

    private fun source(): String {
        val rel = "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt"
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        repeat(5) {
            val candidate = File(dir, rel)
            if (candidate.isFile) return candidate.readText()
            dir = dir?.parentFile
        }
        error("PrinterRepository.kt not found under ${System.getProperty("user.dir")}")
    }

    /** The argument list of each `return runWithSubmissionGuard(` call, up to the lambda that follows it. */
    private fun callSiteArguments(src: String): List<String> {
        val marker = Regex("""return runWithSubmissionGuard\(""")
        return marker.findAll(src).map { match ->
            val rest = src.substring(match.range.last + 1)
            // The arguments end where the trailing lambda starts.
            rest.substringBefore("\n        ) {")
        }.toList()
    }

    @Test
    fun `every guard call site passes the send plan`() {
        val calls = callSiteArguments(source())
        assertEquals(
            "the guard is called from the text, prepared-file and file submission paths; a different number " +
                "means a call site was added or removed and this test has to be read again",
            3,
            calls.size
        )
        calls.forEachIndexed { index, args ->
            // If the split above ever stops landing on the lambda, every assertion below would pass on a
            // fragment that happens to contain the whole body. Pin the shape.
            // The bound went up when the prepared-file site started carrying the confirmation answer as
            // a named argument; it guards against reading the whole body, it is not a budget.
            assertTrue("call site #${index + 1} was not cut at its lambda, so this test is reading too much", args.length < 900)
            assertTrue(
                "call site #${index + 1} does not pass sendPlan, so its submissions skip the 30.2 recheck: $args",
                args.contains("sendPlan = SendPlan.of(")
            )
        }
    }

    @Test
    fun `every guard call site carries the human's answer`() {
        // 30.2 stage B: the answer travels on the plan, so a call site that stops passing it would leave
        // an unconfirmed plan to be refused - or, worse, to be sent if the guard ever softened. Either
        // the gesture itself is the answer, or the plan's own value is passed straight through.
        val calls = callSiteArguments(source())
        calls.forEachIndexed { index, args ->
            assertTrue(
                "call site #${index + 1} carries no confirmation answer: $args",
                args.contains("confirmed = true") || args.contains("confirmed = planConfirmed")
            )
        }
    }

    @Test
    fun `the guard core still runs the send recheck`() {
        val src = source()
        assertTrue(
            "runWithSubmissionGuardCore no longer calls PrintDecisionRevalidation.compareSend, so the plan " +
                "being sent is not compared with a fresh decision at all",
            src.contains("PrintDecisionRevalidation.compareSend(")
        )
        assertTrue(
            "the guard core no longer stops the send when the plan changed",
            src.contains("PrintDecisionChangedException(revalidation)")
        )
        assertTrue(
            "runWithSubmissionGuardCore no longer asks PrintDecisionRevalidation.confirmationRefusal, so a " +
                "plan that needed confirmation and carries no answer is not refused anywhere",
            src.contains("PrintDecisionRevalidation.confirmationRefusal(")
        )
    }
}
