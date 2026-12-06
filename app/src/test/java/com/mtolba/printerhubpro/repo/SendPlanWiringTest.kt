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
            assertTrue("call site #${index + 1} was not cut at its lambda, so this test is reading too much", args.length < 400)
            assertTrue(
                "call site #${index + 1} does not pass sendPlan, so its submissions skip the 30.2 recheck: $args",
                args.contains("sendPlan = SendPlan.of(")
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
    }
}
