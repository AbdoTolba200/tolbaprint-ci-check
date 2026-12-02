package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Mandatory reliability tests (B + E partial): duplicate-submission prevention and
 * no-silent-resend policy, exercised against the PRODUCTION guard and fallback policy
 * (printing/PrintSubmissionGuard.kt — the exact code PrinterRepository delegates to).
 */
class PrintSubmissionGuardTest {

    private fun key(
        kind: String = "TEXT",
        printer: String = "printer-1",
        payload: String = "A4|1|PORTRAIT|NORMAL|MONO|SIMPLEX|All|Fit|Auto",
        document: String = "sha1:abc"
    ) = listOf(kind, printer, payload, document).joinToString("|")

    @Test
    fun `same submission key concurrently - exactly one payload is sent`() = runBlocking {
        val guard = PrintSubmissionGuard(duplicateWindowMs = 5000)
        var payloadSends = 0
        val results = (1..40).map {
            async(Dispatchers.Default) {
                guard.run(key()) {
                    delay(50) // simulate the transport in flight
                    payloadSends += 1
                    Result.success(Unit)
                }
            }
        }.awaitAll()

        assertEquals(1, payloadSends)
        val blocked = results.count { it.isFailure }
        assertEquals(39, blocked)
        blockedMessage(results)
    }

    @Test
    fun `second submission after success within the window is rejected`() = runBlocking {
        val guard = PrintSubmissionGuard(duplicateWindowMs = 5000)
        val first = guard.run(key()) { Result.success(Unit) }
        assertTrue(first.isSuccess)
        var payloadSends = 0
        val second = guard.run(key()) {
            payloadSends += 1
            Result.success(Unit)
        }
        assertTrue("Rapid re-submit must be blocked", second.isFailure)
        assertEquals("No second payload may be enqueued", 0, payloadSends)
        blockedMessage(listOf(second))
    }

    @Test
    fun `failed submissions are never recorded as successes and need explicit user action`() = runBlocking {
        val guard = PrintSubmissionGuard(duplicateWindowMs = 5000)
        val failed = guard.run(key()) { Result.failure<Unit>(IllegalStateException("transport down")) }
        assertTrue(failed.isFailure)
        // A failed submission frees the key immediately — an EXPLICIT user retry is
        // possible. The pipeline itself contains no automatic retry loop (verified by
        // the fallback policy tests below), so nothing resubmits on its own.
        var attempts = 0
        val explicitRetry = guard.run(key()) {
            attempts += 1
            Result.success(Unit)
        }
        assertTrue(explicitRetry.isSuccess)
        assertEquals(1, attempts)
    }

    @Test
    fun `timeout without state change never triggers an automatic resend`() {
        // A timeout may have happened AFTER the body was flushed: the fallback policy
        // must refuse to resend the document through another transport.
        assertFalse(
            "SocketTimeout must not trigger protocol fallback (uncertain outcome)",
            TransportFallbackPolicy.mayFallbackAfter(SocketTimeoutException("read timed out"))
        )
        assertFalse(
            TransportFallbackPolicy.mayFallbackAfter(IllegalStateException("IPP Print-Job failed", SocketTimeoutException("t")))
        )
    }

    @Test
    fun `provably pre-send failures may fall back to the next protocol`() {
        assertTrue(TransportFallbackPolicy.mayFallbackAfter(ConnectException("Connection refused")))
        assertTrue(TransportFallbackPolicy.mayFallbackAfter(UnknownHostException("printer.local")))
        assertTrue(TransportFallbackPolicy.mayFallbackAfter(NoRouteToHostException("no route")))
    }

    @Test
    fun `uncertain outcome and cancel signals are never fallback candidates`() {
        assertFalse(
            "Uncertain IPP/LPD outcome must never auto-retry",
            TransportFallbackPolicy.mayFallbackAfter(
                PrintOutcomeUncertainException("نتيجة إرسال المهمة غير مؤكدة")
            )
        )
        assertFalse(
            "Cancel must abort the whole submission",
            TransportFallbackPolicy.mayFallbackAfter(PrintJobCanceledSignal("cancelled mid-send"))
        )
    }

    @Test
    fun `activity recreation simulation - a fresh request with a new trace id does not resubmit while the old one is active`() = runBlocking {
        val guard = PrintSubmissionGuard(duplicateWindowMs = 5000)
        // Original submission in flight (e.g. Activity recreated mid-print).
        val inFlight = async(Dispatchers.Default) {
            guard.run(key()) {
                delay(150)
                Result.success(Unit)
            }
        }
        delay(30)
        // Duplicate event (double-tap / recreated Activity re-fires the same action):
        // same document + printer + settings => same submission key => blocked, and the
        // in-flight job completes exactly once.
        val duplicate = guard.run(key()) { Result.success(Unit) }
        assertTrue("Duplicate event must be rejected while the original is active", duplicate.isFailure)
        assertTrue(inFlight.await().isSuccess)
    }

    @Test
    fun `guard window expiry allows a deliberate resubmission`() = runBlocking {
        var now = 100_000L
        val guard = PrintSubmissionGuard(duplicateWindowMs = 5000, clock = { now })
        assertTrue(guard.run(key()) { Result.success(Unit) }.isSuccess)
        now += 6_000L
        var sends = 0
        val second = guard.run(key()) {
            sends += 1
            Result.success(Unit)
        }
        assertTrue("After the window a new explicit submission is allowed", second.isSuccess)
        assertEquals(1, sends)
    }

    private fun blockedMessage(results: List<Result<Unit>>) {
        results.filter { it.isFailure }.forEach { result ->
            val message = result.exceptionOrNull()?.message.orEmpty()
            assertTrue(
                "Rejections must say why: $message",
                message.contains("Duplicate print submission blocked")
            )
        }
    }

    // ---- Rule: never fall back from an encrypted transport to a plaintext one. ----
    // These pin the RULE, not today's exception types. Every error shape the policy would
    // accept as a pre-send failure is tried, bare and wrapped, so an IPP send that one day
    // surfaces as ConnectException still cannot produce a RAW or LPD attempt.

    private fun preSendErrors(): List<Throwable> {
        val bare = listOf(
            ConnectException("Connection refused"),
            UnknownHostException("printer.local"),
            NoRouteToHostException("no route")
        )
        return bare + bare.map { IllegalStateException("IPP Print-Job failed", it) }
    }

    @Test
    fun encryptedFailureNeverFallsBackToRawOrLpd() {
        for (error in preSendErrors()) {
            for (next in listOf(PrinterProtocol.RAW, PrinterProtocol.LPD)) {
                assertFalse(
                    "encrypted transport must not fall back to ${next.name} after $error",
                    TransportFallbackPolicy.mayFallback(failedWasEncrypted = true, next = next, error = error)
                )
            }
        }
    }

    @Test
    fun noNextProtocolMeansNoFallback() {
        for (error in preSendErrors()) {
            assertFalse(TransportFallbackPolicy.mayFallback(failedWasEncrypted = false, next = null, error = error))
            assertFalse(TransportFallbackPolicy.mayFallback(failedWasEncrypted = true, next = null, error = error))
        }
    }

    @Test
    fun plaintextToPlaintextFallbackIsStillAllowedOnPreSendFailure() {
        assertTrue(
            TransportFallbackPolicy.mayFallback(
                failedWasEncrypted = false,
                next = PrinterProtocol.LPD,
                error = ConnectException("Connection refused")
            )
        )
        assertFalse(
            TransportFallbackPolicy.mayFallback(
                failedWasEncrypted = false,
                next = PrinterProtocol.LPD,
                error = SocketTimeoutException("read timed out")
            )
        )
    }

    @Test
    fun rawAndLpdAreTheOnlyPlaintextTransports() {
        assertTrue(TransportFallbackPolicy.isPlaintextTransport(PrinterProtocol.RAW))
        assertTrue(TransportFallbackPolicy.isPlaintextTransport(PrinterProtocol.LPD))
        assertFalse(TransportFallbackPolicy.isPlaintextTransport(PrinterProtocol.IPP))
    }
}
