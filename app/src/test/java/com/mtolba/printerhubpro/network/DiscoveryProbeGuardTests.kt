package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun ascii(s: String) = s.toByteArray(Charsets.US_ASCII)
private fun bytes(vararg i: Int) = ByteArray(i.size) { i[it].toByte() }
private fun refused(v: ProbeVerdict) = (v as ProbeVerdict.Refused).code
private val UEL_BYTES = bytes(0x1B, 0x25, 0x2D, 0x31, 0x32, 0x33, 0x34, 0x35, 0x58)

class Row51_18ReadOnlyProbesOnlyTest {
    @Test
    fun readsOfHttpAndTlsAreAllowed() {
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, method = "GET")))
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, method = "head")))
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.TLS_CERT_READ)))
    }

    @Test
    fun httpWritesAndBodiesAreRefused() {
        assertEquals("HTTP_METHOD_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, method = "POST"))))
        assertEquals("HTTP_METHOD_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ))))
        // The bytes now decide the method, so a payload of "x" is refused for having no readable
        // method rather than for carrying a body. It is still refused, and for a more precise reason.
        assertEquals("HTTP_METHOD_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, ascii("x"), "GET"))))
        assertEquals("PAYLOAD_TOO_LARGE", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, ByteArray(5000), "GET"))))
    }
}

/**
 * Spec 51.19 forbids document data, print commands and PJL that changes device state. The spec does not list
 * the refused PJL commands. The list below (SET, DEFAULT, ENTER LANGUAGE, JOB, RDYMSG, INITIALIZE, USTATUS)
 * is an implementation choice derived from that principle, not spec wording. INFO ID is allowed: row 51.6
 * names it and it changes no state.
 */
class Row51_19NoDocumentOrStateChangingCommandsTest {
    @Test
    fun readOnlyPjlIsAllowedWithOrWithoutUel() {
        val cmd = ascii("@PJL INFO ID\r\n")
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, cmd)))
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, UEL_BYTES + cmd + UEL_BYTES)))
    }

    @Test
    fun stateChangingAndPrintStartingPjlIsRefused() {
        for (c in listOf("@PJL SET COPIES=5", "@PJL DEFAULT PAPER=A4", "@PJL ENTER LANGUAGE=PCL", "@PJL JOB NAME=\"x\"", "@PJL RDYMSG DISPLAY=\"x\"", "@PJL INITIALIZE", "@PJL USTATUS DEVICE=ON")) {
            assertEquals(c, "PJL_COMMAND_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, ascii(c + "\r\n")))))
        }
    }

    @Test
    fun aReadFollowedByADocumentIsRefusedAsAWhole() {
        val sneaky = ascii("@PJL INFO ID\r\n") + ascii("%!PS-Adobe\nshowpage\n")
        assertEquals("PJL_COMMAND_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, sneaky))))
        assertEquals("PJL_NON_TEXT_BYTES", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, ascii("@PJL INFO ID\n") + bytes(0x00, 0xFF)))))
    }

}

class Row51_20ProbeTimeoutAttemptsAndRecordTest {
    private var now = 0L
    private fun runner(max: Int = ProbeBudget.ATTEMPTS_PER_STAGE) = ProbeRunner({ now }, max)
    private val readReq = ProbeRequest(ProbeKind.HTTP_READ, method = "GET")

    @Test
    fun timeoutIsClampedIntoTheShortWindow() {
        var seen = -1
        runner().run("d", readReq, 60000) { t -> seen = t; ProbeOutcome.Ok(1) }
        assertEquals(ProbeBudget.MAX_TIMEOUT_MS, seen)
        runner().run("d", readReq, 10) { t -> seen = t; ProbeOutcome.Ok(1) }
        assertEquals(ProbeBudget.MIN_TIMEOUT_MS, seen)
    }

    @Test
    fun retryableFailuresStopAtTheAttemptCeiling() {
        val r = runner(2)
        var calls = 0
        val out = r.run("d", readReq, 500) { _ -> calls++; now += 40; ProbeOutcome.Failed("TIMEOUT", retryable = true) }
        assertEquals(2, calls)
        assertEquals(ProbeOutcome.Failed("TIMEOUT", true), out)
        assertEquals(listOf(1, 2), r.records.map { it.attempt })
        assertTrue(r.records.all { it.result == "TIMEOUT" && it.durationMs == 40L })
    }

    @Test
    fun theDefaultCeilingIsTheSharedBudgetsOneAttempt() {
        var calls = 0
        runner().run("d", readReq, 500) { _ -> calls++; ProbeOutcome.Failed("TIMEOUT", retryable = true) }
        assertEquals(ProbeBudget.ATTEMPTS_PER_STAGE, calls)
    }

    @Test
    fun successAndDefinitiveFailureStopImmediatelyAndAreRecorded() {
        val r = runner(3)
        var calls = 0
        r.run("d", readReq, 500) { _ -> calls++; ProbeOutcome.Ok("x") }
        r.run("d2", readReq, 500) { _ -> calls++; ProbeOutcome.Failed("REFUSED_BY_DEVICE", retryable = false) }
        assertEquals(2, calls)
        assertEquals(listOf("OK", "REFUSED_BY_DEVICE"), r.records.map { it.result })
    }

    @Test
    fun aRefusedRequestIsNeverRunAndIsRecorded() {
        val r = runner()
        var calls = 0
        val out = r.run("d", ProbeRequest(ProbeKind.PJL_READ, ascii("@PJL SET X=1")), 500) { _ -> calls++; ProbeOutcome.Ok(1) }
        assertEquals(0, calls)
        assertEquals(ProbeOutcome.Failed("REFUSED_PJL_COMMAND_NOT_READ", false), out)
        assertEquals("REFUSED_PJL_COMMAND_NOT_READ", r.records.single().result)
    }

    @Test
    fun anHttpReadIsJudgedFromItsBytesNotFromTheParameter() {
        val clean = ascii("GET / HTTP/1.1\r\nHost: 192.168.1.5\r\n\r\n")
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, clean, "GET")))
        // A POST written in the bytes is refused even when the parameter claims GET.
        val post = ascii("POST /ipp/print HTTP/1.1\r\nHost: 192.168.1.5\r\n\r\n")
        assertEquals("HTTP_METHOD_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, post, "GET"))))
        // A read with a body after the blank line is refused.
        val withBody = ascii("GET / HTTP/1.1\r\nHost: 192.168.1.5\r\n\r\nPRINT THIS")
        assertEquals("HTTP_BODY_NOT_ALLOWED", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, withBody, "GET"))))
        // A declared length with no body in the payload is a body that would follow it: refused.
        val declared = ascii("GET / HTTP/1.1\r\nHost: 192.168.1.5\r\nContent-Length: 11\r\n\r\n")
        assertEquals("HTTP_BODY_NOT_ALLOWED", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, declared, "GET"))))
        // A HEAD is a read, and its zero length is not a body.
        val head = ascii("HEAD / HTTP/1.1\r\nHost: 192.168.1.5\r\nContent-Length: 0\r\n\r\n")
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, head, "HEAD")))
    }

    @Test
    fun aCallerWithNoBytesIsJudgedOnItsParameterAndThatIsTheKnownHole() {
        // Documented rather than hidden: with an empty payload there is nothing to read, so the
        // parameter is all there is. This closes when the discovery fetch stops building its own
        // request inside the probe.
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, method = "GET")))
        assertEquals("HTTP_METHOD_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ))))
    }
}
