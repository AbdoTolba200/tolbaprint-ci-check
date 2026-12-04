package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 3.3: known and non-standard protocols and ports (IPP 631, IPPS 443 or the announced port,
 * RAW 9100, LPD 515, HTTP 80, HTTPS 443, additional 8631 / 10631, configurable 2525 / 1234), an
 * open TCP port is not proof the protocol works, no IPP to a RAW or LPD port without proof, and a
 * safe probe per protocol. Pure JVM. The wire side of "no IPP to RAW or LPD" is asserted in
 * native/printer_core/tests/adaptive_probe_wire.rs (silent_server_is_raw_candidate_with_honest_weak_evidence
 * and lpd_acking_server_is_classified_lpd call assert_probe_uses_only_safe_writes with no IPP POST allowed).
 */
class Row3_3ProtocolPortsTest {

    @Test fun everyPortTheSentenceNamesIsScanned() {
        val ports = PrinterNetworkTools.candidatePrinterPorts()
        listOf(631, 443, 9100, 515, 80, 8631, 10631).forEach { assertTrue("port $it", it in ports) }
    }

    @Test fun aConfiguredPortIsScannedOnlyWhenItWasGiven() {
        assertFalse(2525 in PrinterNetworkTools.candidatePrinterPorts())
        assertFalse(1234 in PrinterNetworkTools.candidatePrinterPorts(0))
        assertTrue(2525 in PrinterNetworkTools.candidatePrinterPorts(2525))
        assertTrue(1234 in PrinterNetworkTools.candidatePrinterPorts(1234))
        assertEquals(PrinterNetworkTools.candidatePrinterPorts(2525).size, PrinterNetworkTools.candidatePrinterPorts(2525).distinct().size)
    }

    @Test fun anOpenPortOnlyGivesAPriorNeverAProvenProtocol() {
        assertEquals("RAW", PrinterNetworkTools.portPriorProtocol(listOf(9100)))
        assertEquals("LPD", PrinterNetworkTools.portPriorProtocol(listOf(515)))
        assertEquals("IPP", PrinterNetworkTools.portPriorProtocol(listOf(8631)))
        assertEquals("IPP", PrinterNetworkTools.portPriorProtocol(listOf(10631)))
        // Web ports and silence suggest no print protocol at all.
        assertEquals("UNKNOWN", PrinterNetworkTools.portPriorProtocol(listOf(80, 443)))
        assertEquals("UNKNOWN", PrinterNetworkTools.portPriorProtocol(emptyList()))
        // The label a prior gets says so; only a probe answer keeps the bare name.
        assertEquals("IPP (port only)", ProbeBudget.capabilityLabel("IPP", proven = false))
        assertEquals("RAW (port only)", ProbeBudget.capabilityLabel("RAW", proven = false))
        assertEquals("LPD (port only)", ProbeBudget.capabilityLabel("LPD", proven = false))
        assertEquals("IPP", ProbeBudget.capabilityLabel("IPP", proven = true))
    }

    @Test fun additionalIppPortsAndAConfiguredPortReachTheProtocolProbe() {
        val c1 = PrinterNetworkTools.protocolProbeCandidates(listOf(8631, 10631))
        assertTrue(8631 in c1 && 10631 in c1)
        assertEquals(listOf(2525), PrinterNetworkTools.protocolProbeCandidates(listOf(2525), hintedPort = 2525))
        assertEquals(listOf(1234), PrinterNetworkTools.protocolProbeCandidates(listOf(1234), hintedPort = 1234))
        // An open port nobody announced and nobody configured is not probed.
        assertTrue(PrinterNetworkTools.protocolProbeCandidates(listOf(2525)).isEmpty())
        // 80 and 443 are read by the web stage, never guessed as a print protocol.
        assertTrue(PrinterNetworkTools.protocolProbeCandidates(listOf(80, 443)).isEmpty())
        assertTrue(PrinterNetworkTools.protocolProbeCandidates(listOf(80, 443), hintedPort = 443).isEmpty())
        // The standard ports keep going to the probe, and a configured port goes first.
        val standard = PrinterNetworkTools.protocolProbeCandidates(listOf(515, 631, 9100))
        assertEquals(setOf(515, 631, 9100), standard.toSet())
        assertEquals(2525, PrinterNetworkTools.protocolProbeCandidates(listOf(631, 2525, 9100), hintedPort = 2525).first())
    }

    @Test fun theProbeNeverRunsOnMoreThanTheBudgetedPorts() {
        val many = listOf(631, 9100, 9101, 9102, 9103, 515, 8631, 10631)
        val picked = PrinterNetworkTools.protocolProbeCandidates(many)
        assertEquals(PrinterNetworkTools.MAX_PROTOCOL_PROBE_PORTS, picked.size)
        assertEquals(picked.size, picked.distinct().size)
    }

    @Test fun mdnsServiceTypesNameTheProtocolTheyAnnounce() {
        assertEquals("IPPS", PrinterNetworkTools.parseMdnsProtocolGuess("_ipps._tcp."))
        assertEquals("IPP", PrinterNetworkTools.parseMdnsProtocolGuess("_ipp._tcp."))
        assertEquals("RAW", PrinterNetworkTools.parseMdnsProtocolGuess("_pdl-datastream._tcp."))
        assertEquals("LEGACY", PrinterNetworkTools.parseMdnsProtocolGuess("_printer._tcp."))
        assertEquals("UNKNOWN", PrinterNetworkTools.parseMdnsProtocolGuess("_http._tcp."))
    }

    private fun ippBytes(operation: Int) = byteArrayOf(
        1, 1, (operation shr 8).toByte(), operation.toByte(), 0, 0, 0, 1, 3,
    )

    @Test fun theIppProbeIsAReadAndNeverAPrintJob() {
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.IPP_GET_PRINTER_ATTRIBUTES, ippBytes(0x000B))))
        val printJob = DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.IPP_GET_PRINTER_ATTRIBUTES, ippBytes(0x0002)))
        assertTrue(printJob is ProbeVerdict.Refused)
        val sendDocument = DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.IPP_GET_PRINTER_ATTRIBUTES, ippBytes(0x0006)))
        assertTrue(sendDocument is ProbeVerdict.Refused)
    }

    @Test fun rawAndLpdProbesCarryNoPrintData() {
        // A PJL probe may only read; entering a language or starting a job is refused.
        val read = "\u001B%-12345X@PJL INFO ID\r\n\u001B%-12345X".toByteArray(Charsets.US_ASCII)
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, read)))
        val job = "@PJL ENTER LANGUAGE=PCL\r\n".toByteArray(Charsets.US_ASCII)
        assertTrue(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, job)) is ProbeVerdict.Refused)
        // A document-sized payload is refused outright.
        val big = ByteArray(DiscoveryProbeGuard.MAX_PAYLOAD_BYTES + 1) { 0x41 }
        assertTrue(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, big)) is ProbeVerdict.Refused)
        // HTTP and TLS probes are reads too: no body, no method that changes anything.
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, method = "GET")))
        assertTrue(DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.HTTP_READ, method = "POST")) is ProbeVerdict.Refused)
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.TLS_CERT_READ)))
    }
}
