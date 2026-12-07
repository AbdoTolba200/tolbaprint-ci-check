package com.mtolba.printerhubpro.flutter

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50.45: the resend of unconfirmed pages never happens without a second, explicit answer, and never sends when the
 * request is missing its job or carries no answer at all.
 *
 * Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class UncertainResendRequestTest {

    private class Refused(val code: String, message: String) : Exception(message)

    private fun refusal(e: Throwable): String? = (e as? Refused)?.code

    @Test
    fun anExplicitAnswerIsTheOnlyOneThatSends() = runBlocking {
        var called = 0
        val result = UncertainResendRequest.run(
            originalKey = "key-1",
            expectedTargetPrinterId = "prn-2",
            explicit = true,
            resend = { key, expected ->
                called++
                assertEquals("key-1", key)
                assertEquals("prn-2", expected)
                Result.success(Unit)
            },
            refusal = ::refusal
        )
        assertEquals(mapOf("ok" to true), result)
        assertEquals(1, called)
    }

    @Test
    fun noAnswerAtAllIsRefusedAndNothingIsSent() = runBlocking {
        var called = 0
        val result = UncertainResendRequest.run(
            originalKey = "key-1",
            expectedTargetPrinterId = null,
            explicit = null,
            resend = { _, _ ->
                called++
                Result.success(Unit)
            },
            refusal = ::refusal
        )
        assertEquals(false, result["ok"])
        assertEquals("NOT_EXPLICIT", result["code"])
        assertEquals(0, called)
    }

    @Test
    fun aRequestWithoutAJobIsRefused() = runBlocking {
        val result = UncertainResendRequest.run(
            originalKey = "   ",
            expectedTargetPrinterId = null,
            explicit = true,
            resend = { _, _ -> Result.success(Unit) },
            refusal = ::refusal
        )
        assertEquals("MISSING_ORIGINAL_KEY", result["code"])
    }

    @Test
    fun aRefusalKeepsItsOwnCodeForTheScreen() = runBlocking {
        val result = UncertainResendRequest.run(
            originalKey = "key-1",
            expectedTargetPrinterId = "prn-2",
            explicit = true,
            resend = { _, _ -> Result.failure(Refused("PLAN_CHANGED", "moved")) },
            refusal = ::refusal
        )
        assertEquals("PLAN_CHANGED", result["code"])
        assertTrue(result["ok"] == false)
    }
}
