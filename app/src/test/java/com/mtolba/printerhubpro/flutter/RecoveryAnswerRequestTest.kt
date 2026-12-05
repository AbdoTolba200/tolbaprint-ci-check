package com.mtolba.printerhubpro.flutter

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 34.25: the answer path records what the user chose, never invents one, and keeps the repository's refusal code so the
 * screen can tell PLAN_CHANGED (the plan moved under it) from NO_PLAN (there is nothing to answer).
 */
class RecoveryAnswerRequestTest {

    private class Refused(val code: String, message: String) : Exception(message)

    private val refusal: (Throwable) -> String? = { error -> (error as? Refused)?.code }

    @Test
    fun row34_25_an_answer_with_no_job_key_is_refused_before_anything_is_recorded() = runBlocking {
        var called = false
        val out = RecoveryAnswerRequest.run(
            originalKey = "   ",
            approved = true,
            expectedTargetPrinterId = null,
            answer = { _, _, _ -> called = true; Result.success(Unit) },
            refusal = refusal
        )
        assertEquals(false, out["ok"])
        assertEquals("MISSING_ORIGINAL_KEY", out["code"])
        assertFalse("nothing is recorded without a job", called)
    }

    @Test
    fun row34_25_an_answer_that_does_not_say_yes_or_no_is_refused() = runBlocking {
        var called = false
        val out = RecoveryAnswerRequest.run(
            originalKey = "job-1",
            approved = null,
            expectedTargetPrinterId = null,
            answer = { _, _, _ -> called = true; Result.success(Unit) },
            refusal = refusal
        )
        assertEquals(false, out["ok"])
        assertEquals("MISSING_ANSWER", out["code"])
        assertFalse("no default answer is assumed", called)
    }

    @Test
    fun row34_25_a_decline_is_recorded_and_sends_nothing() = runBlocking {
        var seenApproved: Boolean? = null
        val out = RecoveryAnswerRequest.run(
            originalKey = "job-1",
            approved = false,
            expectedTargetPrinterId = null,
            answer = { _, approved, _ -> seenApproved = approved; Result.success(Unit) },
            refusal = refusal
        )
        assertEquals(true, out["ok"])
        assertEquals(false, seenApproved)
    }

    @Test
    fun row34_25_the_printer_the_screen_showed_travels_with_the_answer() = runBlocking {
        var seenTarget: String? = "unset"
        RecoveryAnswerRequest.run(
            originalKey = "job-1",
            approved = true,
            expectedTargetPrinterId = "  printer-2  ",
            answer = { _, _, expected -> seenTarget = expected; Result.success(Unit) },
            refusal = refusal
        )
        assertEquals("printer-2", seenTarget)
    }

    @Test
    fun row34_25_an_empty_expected_printer_is_null_so_the_original_is_the_target() = runBlocking {
        var seenTarget: String? = "unset"
        RecoveryAnswerRequest.run(
            originalKey = "job-1",
            approved = true,
            expectedTargetPrinterId = "   ",
            answer = { _, _, expected -> seenTarget = expected; Result.success(Unit) },
            refusal = refusal
        )
        assertNull(seenTarget)
    }

    @Test
    fun row34_25_a_moved_plan_keeps_its_refusal_code() = runBlocking {
        val out = RecoveryAnswerRequest.run(
            originalKey = "job-1",
            approved = true,
            expectedTargetPrinterId = "printer-2",
            answer = { _, _, _ ->
                Result.failure(Refused("PLAN_CHANGED", "The plan now points to a different printer than the one you were shown."))
            },
            refusal = refusal
        )
        assertEquals(false, out["ok"])
        assertEquals("PLAN_CHANGED", out["code"])
        assertTrue((out["message"] as String).contains("different printer"))
    }

    @Test
    fun row34_25_a_failure_with_no_code_still_answers_in_the_same_shape() = runBlocking {
        val out = RecoveryAnswerRequest.run(
            originalKey = "job-1",
            approved = true,
            expectedTargetPrinterId = null,
            answer = { _, _, _ -> Result.failure(IllegalStateException("boom")) },
            refusal = refusal
        )
        assertEquals(false, out["ok"])
        assertEquals("ANSWER_FAILED", out["code"])
        assertEquals("boom", out["message"])
    }

    @Test
    fun row34_25_a_cancelled_answer_is_not_turned_into_a_refusal() = runBlocking {
        var propagated = false
        try {
            RecoveryAnswerRequest.run(
                originalKey = "job-1",
                approved = true,
                expectedTargetPrinterId = null,
                answer = { _, _, _ -> throw CancellationException("cancelled") },
                refusal = refusal
            )
        } catch (cancelled: CancellationException) {
            propagated = cancelled.message == "cancelled"
        }
        assertTrue(propagated)
    }
}
