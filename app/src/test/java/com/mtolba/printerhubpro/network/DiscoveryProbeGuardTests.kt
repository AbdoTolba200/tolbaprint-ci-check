package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun ascii(s: String) = s.toByteArray(Charsets.US_ASCII)
private fun bytes(vararg i: Int) = ByteArray(i.size) { i[it].toByte() }
private fun refused(v: ProbeVerdict) = (v as ProbeVerdict.Refused).code
private val UEL_BYTES = bytes(0x1B, 0x25, 0x2D, 0x31, 0x32, 0x33, 0x34, 0x35, 0x58)

private fun ipp(op: Int, trailing: ByteArray = ByteArray(0)) =
    bytes(0x01, 0x01, op shr 8, op and 0xFF, 0, 0, 0, 1, 0x01, 0x47, 0, 0, 0, 0x03) + trailing

private fun snmp(version: Int, pdu: Int) = bytes(0x30, 0x1A, 0x02, 0x01, version, 0x04, 0x06, 0x70, 0x75, 0x62, 0x6C, 0x69, 0x63, pdu, 0x0D)

class Row51_18ReadOnlyProbesOnlyTest {
    @Test
    fun readsOfIppSnmpHttpAndTlsAreAllowed() {
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.IPP_GET_PRINTER_ATTRIBUTES, ipp(0x000B))))
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.SNMP_READ, snmp(0, 0xA0))))
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, method = "GET")))
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, method = "head")))
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.TLS_CERT_READ)))
    }

    @Test
    fun printingIppOperationsAreRefused() {
        for (op in listOf(0x0002, 0x0003, 0x0005, 0x0006)) {
            assertEquals("IPP_OPERATION_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.IPP_GET_PRINTER_ATTRIBUTES, ipp(op)))))
        }
    }

    @Test
    fun snmpSetAndWritesAreRefused() {
        assertEquals("SNMP_SET_REFUSED", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.SNMP_READ, snmp(0, 0xA3)))))
        assertEquals("SNMP_VERSION_NOT_INSPECTABLE", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.SNMP_READ, snmp(3, 0xA0)))))
    }

    @Test
    fun httpWritesAndBodiesAreRefused() {
        assertEquals("HTTP_METHOD_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, method = "POST"))))
        assertEquals("HTTP_METHOD_NOT_READ", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ))))
        assertEquals("HTTP_BODY_NOT_ALLOWED", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, ascii("x"), "GET"))))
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

    @Test
    fun ippCarryingADocumentAfterTheAttributesIsRefused() {
        val withDoc = ipp(0x000B, ascii("%PDF-1.4 document bytes"))
        assertEquals("IPP_TRAILING_DATA", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.IPP_GET_PRINTER_ATTRIBUTES, withDoc))))
        assertEquals("PAYLOAD_TOO_LARGE", refused(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.IPP_GET_PRINTER_ATTRIBUTES, ByteArray(5000)))))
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
}
