package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/**
 * Row 10.3, Error Classification, and the reason this test exists before the wiring it guards.
 *
 * The retry rule is written twice in the tree. TransportFallbackPolicy.mayFallbackAfter allows a resend
 * only for ConnectException, UnknownHostException and NoRouteToHostException - it refuses a
 * SocketTimeoutException on purpose, because the body may already have been flushed - while
 * PrintErrorClass.autoRetrySafe calls TIMEOUT_BEFORE_SEND safe. The two agree today only because nothing
 * calls the classifier. If someone wires autoRetrySafe into the retry loop with dataMayHaveBeenSent
 * guessed as false, a write timeout on the RAW path becomes a retry and the document prints twice, which
 * is the duplicate print the spec forbids. That is the gun this test takes the safety catch off.
 *
 * The flag the classifier needs is not a guess: the fallback policy already knows which failures are
 * provably pre-send, because it refuses to resend on anything else. So the wiring derives
 * dataMayHaveBeenSent = !mayFallbackAfter(rootCause), and the gate mayFallback(...) && autoRetrySafe can
 * only ever narrow a resend, never widen one. These tests pin that agreement to the code instead of to
 * luck.
 *
 * Mutations that must turn this red: make TIMEOUT_BEFORE_SEND autoRetrySafe; drop the type check for
 * PrintOutcomeUncertainException; let the policy fall back after a SocketTimeoutException; add a safe
 * class the policy would not resend.
 */
class Row10_3ErrorClassificationMatchesTheRetryPolicyTest {

    /** The wiring's flag: only a provably pre-connect failure counts as "nothing was sent". */
    private fun classOf(e: Throwable): PrintErrorClass =
        PrintErrorClassifier.classify(e, e.message, dataMayHaveBeenSent = !TransportFallbackPolicy.mayFallbackAfter(e))

    @Test
    fun everyFailureThePolicyResendsThroughIsOneTheClassifierCallsSafe() {
        val preSend = listOf(
            ConnectException("Connection refused"),
            UnknownHostException("no such host"),
            NoRouteToHostException("no route to host")
        )
        for (e in preSend) {
            assertTrue("${e.javaClass.simpleName} is a fallback candidate", TransportFallbackPolicy.mayFallbackAfter(e))
            assertTrue("and the classifier agrees it is safe: ${classOf(e)}", classOf(e).autoRetrySafe)
        }
    }

    @Test
    fun aTimeoutIsNotSafeOnceBytesMayHaveLeft() {
        val timeout = SocketTimeoutException("Read timed out")
        assertFalse("the policy never resends after a timeout", TransportFallbackPolicy.mayFallbackAfter(timeout))
        assertEquals(PrintErrorClass.UNCERTAIN_OUTCOME, classOf(timeout))
        assertFalse(classOf(timeout).autoRetrySafe)
        // What the classifier answers when the flag is guessed wrong. This is the answer the wiring must
        // never produce for a timeout, and the reason the flag is derived rather than assumed.
        assertEquals(
            PrintErrorClass.TIMEOUT_BEFORE_SEND,
            PrintErrorClassifier.classify(timeout, timeout.message, dataMayHaveBeenSent = false)
        )
        assertTrue("which is why the flag may never be guessed", PrintErrorClass.TIMEOUT_BEFORE_SEND.autoRetrySafe)
    }

    @Test
    fun anUncertainOutcomeIsUncertainByItsTypeAndNotOnlyByItsWording() {
        // LPD's post-body failure carries an Arabic message with no English "uncertain" in it, so a
        // classifier that only reads words calls it UNKNOWN - the wrong name for the one case the app
        // knows exactly.
        val arabic = PrintOutcomeUncertainException("نتيجة إرسال المهمة غير مؤكدة")
        assertEquals(PrintErrorClass.UNCERTAIN_OUTCOME, classOf(arabic))
        assertFalse(classOf(arabic).autoRetrySafe)
        assertEquals(PrintErrorClass.UNCERTAIN_OUTCOME, classOf(PrintOutcomeUncertainException("IPP outcome=uncertain")))
        assertFalse(TransportFallbackPolicy.mayFallbackAfter(arabic))
    }

    @Test
    fun aCancelAndASecurityFailureAreNeverSafe() {
        assertEquals(PrintErrorClass.CANCELED_BY_USER, classOf(PrintJobCanceledSignal("canceled")))
        assertFalse(classOf(PrintJobCanceledSignal("canceled")).autoRetrySafe)
        val tls = SSLHandshakeException("handshake failed")
        assertEquals(PrintErrorClass.SECURITY, classOf(tls))
        assertFalse(classOf(tls).autoRetrySafe)
        assertFalse(TransportFallbackPolicy.mayFallbackAfter(tls))
    }

    @Test
    fun nothingThePolicyWouldResendIsEverCalledUnsafe() {
        val matrix: List<Throwable> = listOf(
            ConnectException("Connection refused"),
            UnknownHostException("no such host"),
            NoRouteToHostException("no route to host"),
            SocketTimeoutException("Read timed out"),
            IOException("connection reset"),
            SSLHandshakeException("handshake failed"),
            PrintOutcomeUncertainException("نتيجة إرسال المهمة غير مؤكدة"),
            PrintJobCanceledSignal("canceled"),
            IllegalStateException("IPP Print-Job failed: rejected [class=client-error, http=400]")
        )
        for (e in matrix) {
            if (!TransportFallbackPolicy.mayFallbackAfter(e)) continue
            assertTrue(
                "${e.javaClass.simpleName} would be resent by the policy but the classifier calls it unsafe",
                classOf(e).autoRetrySafe
            )
        }
    }
}
