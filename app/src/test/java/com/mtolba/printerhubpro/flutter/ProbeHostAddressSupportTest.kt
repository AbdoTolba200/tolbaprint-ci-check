package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic tests for the probeHostAddress bridge support (no Android framework,
 * no native runtime, no Robolectric needed): candidate-port computation mirroring
 * PrinterRepository.scanNow, the evidence-backed printer adoption rule, and the
 * response-map derivation from fake Rust results.
 *
 * Explicit limit: the actual network probing (RustNetBridge.probeHost /
 * adaptiveProbeMany over a live network) CANNOT be unit-tested without a device
 * or emulator — these tests cover only the pure merging/derivation layer. The
 * lambdas inject fake Rust results; no native calls and no faked Android behavior.
 */
class ProbeHostAddressSupportTest {

    // ---- candidatePorts (mirrors PrinterRepository.scanNow) ----

    @Test
    fun autoPortProbesTheStandardPrinterPorts() {
        assertEquals(listOf(631, 9100, 515), ProbeHostAddressSupport.candidatePorts(0))
    }

    @Test
    fun negativePortFallsBackToAuto() {
        assertEquals(listOf(631, 9100, 515), ProbeHostAddressSupport.candidatePorts(-1))
    }

    @Test
    fun explicitPortIsProbedFirstAheadOfDefaults() {
        assertEquals(
            listOf(8631, 631, 9100, 515),
            ProbeHostAddressSupport.candidatePorts(8631)
        )
    }

    @Test
    fun explicitPortMatchingADefaultIsNotDuplicated() {
        assertEquals(listOf(631, 9100, 515), ProbeHostAddressSupport.candidatePorts(631))
        assertEquals(listOf(9100, 631, 515), ProbeHostAddressSupport.candidatePorts(9100))
        assertEquals(listOf(515, 631, 9100), ProbeHostAddressSupport.candidatePorts(515))
    }

    @Test
    fun candidateListIsCappedAtFourEntries() {
        // Even with a custom port the list stays at 4: [port, 631, 9100, 515].
        assertEquals(4, ProbeHostAddressSupport.candidatePorts(9999).size)
    }

    // ---- isAdaptivePortOpen ----

    @Test
    fun closedUnreachableAndUnknownNeverCountAsOpen() {
        listOf("closed", "unreachable", "unknown").forEach { label ->
            val report = adaptiveReport(protocol = label)
            assertFalse("protocol=$label", ProbeHostAddressSupport.isAdaptivePortOpen(report))
        }
    }

    @Test
    fun failedAdaptiveProbeNeverCountsAsOpen() {
        assertFalse(
            ProbeHostAddressSupport.isAdaptivePortOpen(
                adaptiveReport(protocol = "ipp", ok = false)
            )
        )
    }

    @Test
    fun realProtocolLabelCountsAsOpen() {
        assertTrue(
            ProbeHostAddressSupport.isAdaptivePortOpen(adaptiveReport(protocol = "ipp"))
        )
    }

    // ---- bestPrinterReport (doc 08 / doc 12 step 4: an answer that identifies, nothing else) ----

    @Test
    fun aPrinterRelatedReportThatIdentifiesNothingIsNotAdopted() {
        // The shape the old rule adopted on its number: printer-related, confidence 70, an
        // open raw port that said nothing about itself.
        val reports = listOf(
            adaptiveReport(port = 9100, protocol = "raw-jetdirect-candidate", isPrinterRelated = true, confidence = 70)
        )
        assertNull(ProbeHostAddressSupport.bestPrinterReport(reports))
    }

    @Test
    fun theReportRustChoseIsAdoptedWhateverItsConfidence() {
        val chosen = adaptiveReport(port = 631, protocol = "ipp", confidence = 5, adopted = true)
        assertEquals(chosen, ProbeHostAddressSupport.bestPrinterReport(listOf(chosen)))
    }

    @Test
    fun aProbeThatDidNotRunIsNeverAdopted() {
        val reports = listOf(
            adaptiveReport(port = 631, protocol = "ipp", isPrinterRelated = true, confidence = 95, adopted = true, ok = false)
        )
        assertNull(ProbeHostAddressSupport.bestPrinterReport(reports))
    }

    @Test
    fun thePortKotlinWouldHavePreferredIsNotTheOneAdopted() {
        // The flagged report is last in the list, and it is still the one taken: Kotlin reads
        // Rust's answer and does not re-order, which is the whole point of the flag.
        val chosen = adaptiveReport(port = 9100, protocol = "raw", confidence = 90, adopted = true)
        val other = adaptiveReport(port = 631, protocol = "ipp", confidence = 40, identifiesAsPrinter = true)
        assertEquals(chosen, ProbeHostAddressSupport.bestPrinterReport(listOf(other, chosen)))
    }

    // ---- buildResponse ----

    @Test
    fun reachableHostProducesOkResponseWithProbeFindings() {
        val hostResult = hostProbeResult(
            ok = true,
            openPorts = listOf(portResult(631, open = true, responseTimeMs = 12L)),
            detectedProtocols = listOf(
                protocolDetection("ipp", detected = true, port = 631, confidence = 80),
                protocolDetection("ftp", detected = false, port = 21, confidence = 0)
            ),
            classification = "LikelyPrinter",
            confidenceScore = 80,
            isLikelyPrinter = true,
            whyClassified = listOf("ipp: detected on port 631")
        )
        val response = ProbeHostAddressSupport.buildResponse(
            host = "192.168.1.42",
            requestedPort = 0,
            probeHost = { hostResult },
            probePorts = { ports ->
                assertEquals(listOf(631, 9100, 515), ports)
                emptyList()
            }
        )

        assertEquals(true, response["ok"])
        assertEquals("192.168.1.42", response["host"])
        assertEquals(0, response["requestedPort"])
        assertEquals(listOf(631, 9100, 515), response["probedPorts"])
        assertEquals(true, response["reachable"])
        assertEquals(true, response["isPrinterRelated"])
        assertEquals(80, response["confidence"])
        assertEquals(listOf("IPP"), response["protocols"])
        assertEquals("LikelyPrinter", response["classification"])
        assertEquals(listOf("ipp: detected on port 631"), response["evidence"])
        assertEquals(emptyList<String>(), response["probeErrors"])
        @Suppress("UNCHECKED_CAST")
        val openPorts = response["openPorts"] as List<Map<String, Any?>>
        assertEquals(1, openPorts.size)
        assertEquals(631, openPorts[0]["port"])
        assertEquals(true, openPorts[0]["open"])
        assertEquals(12L, openPorts[0]["responseTimeMs"])
    }

    @Test
    fun evidenceBackedAdaptiveFindingOnExplicitPortBecomesClassification() {
        // Host-level probe saw nothing conclusive, but the user-specified port 8631
        // answered with an IPP service: mirrors scanNow's adoption of the best report.
        val hostResult = hostProbeResult(
            ok = true,
            openPorts = emptyList(),
            classification = "ReachableButUnconfirmed",
            confidenceScore = 30,
            isLikelyPrinter = false,
            whyClassified = listOf("No standard printer ports answered.")
        )
        val adaptive = adaptiveReport(
            port = 8631, protocol = "ipp", isPrinterRelated = true, confidence = 95,
            adopted = true,
            evidence = listOf("ipp: HTTP 200 with ipp:// attributes")
        )
        val response = ProbeHostAddressSupport.buildResponse(
            host = "10.0.0.7",
            requestedPort = 8631,
            probeHost = { hostResult },
            probePorts = { ports ->
                assertEquals(listOf(8631, 631, 9100, 515), ports)
                listOf(adaptive)
            }
        )

        assertEquals(true, response["ok"])
        assertEquals(true, response["reachable"])
        assertEquals(true, response["isPrinterRelated"])
        assertEquals(95, response["confidence"])
        assertEquals(listOf("IPP"), response["protocols"])
        assertEquals("IPP", response["classification"])
        // evidence = host-level whyClassified + the adaptive report's evidence, verbatim.
        assertEquals(
            listOf("No standard printer ports answered.", "ipp: HTTP 200 with ipp:// attributes"),
            response["evidence"]
        )
    }

    @Test
    fun closedHostStillYieldsOkWithReachableFalse() {
        // probeHost executed fine (ok=true) but nothing answered: reachable=false,
        // never turned into an error, no invented protocols.
        val hostResult = hostProbeResult(
            ok = true,
            openPorts = emptyList(),
            classification = "Unknown",
            confidenceScore = 0,
            isLikelyPrinter = false,
            whyClassified = listOf("No open ports found.")
        )
        val closedPort = adaptiveReport(port = 8631, protocol = "closed", isPrinterRelated = false, confidence = 0)
        val response = ProbeHostAddressSupport.buildResponse(
            host = "10.0.0.99",
            requestedPort = 8631,
            probeHost = { hostResult },
            probePorts = { listOf(closedPort) }
        )

        assertEquals(true, response["ok"])
        assertEquals(false, response["reachable"])
        assertEquals(false, response["isPrinterRelated"])
        assertEquals(0, response["confidence"])
        assertEquals(emptyList<String>(), response["protocols"])
        assertEquals("Unknown", response["classification"])
        assertEquals(listOf("No open ports found."), response["evidence"])
    }

    @Test
    fun missingRustRuntimeIsReportedAsProbeErrorNotSwallowed() {
        // probeHost returns ok=false when the Rust runtime is not loaded; adaptiveProbeMany
        // throws. Both must surface truthfully: ok=false, reachable=false, probeErrors set.
        val hostResult = hostProbeResult(
            ok = false,
            openPorts = emptyList(),
            classification = "Unknown",
            confidenceScore = 0,
            isLikelyPrinter = false,
            whyClassified = listOf("Rust runtime is not loaded.")
        )
        val response = ProbeHostAddressSupport.buildResponse(
            host = "192.168.1.1",
            requestedPort = 0,
            probeHost = { hostResult },
            probePorts = { _ -> throw IllegalStateException("Rust core is required but not loaded") }
        )

        assertEquals(false, response["ok"])
        // 51.78: nothing was asked of the host - the runtime was not loaded and the adaptive probe
        // threw - so the reachability is unknown, not false. false was the value that drew as a
        // refusal on the screen; null says the app never got an answer, which is all it knows.
        assertNull(response["reachable"])
        assertEquals(false, response["isPrinterRelated"])
        assertEquals(0, response["confidence"])
        assertEquals(emptyList<String>(), response["protocols"])
        assertEquals("Unknown", response["classification"])
        assertEquals(
            listOf("adaptiveProbe: Rust core is required but not loaded"),
            response["probeErrors"]
        )
        assertEquals(listOf("Rust runtime is not loaded."), response["evidence"])
    }

    @Test
    fun thrownHostProbeIsCapturedIntoProbeErrors() {
        val response = ProbeHostAddressSupport.buildResponse(
            host = "192.168.1.2",
            requestedPort = 0,
            probeHost = { error("probe exploded") },
            probePorts = { emptyList() }
        )

        assertEquals(false, response["ok"])
        // 51.78: the host probe threw before it answered, so nothing was asked. Unknown, not false:
        // a false here is the card telling a person the device refused when the app never asked.
        assertNull(response["reachable"])
        assertEquals(emptyList<String>(), response["protocols"])
        assertEquals(1, (response["probeErrors"] as List<*>).size)
        assertTrue(
            (response["probeErrors"] as List<*>).first().toString().startsWith("hostProbe:")
        )
    }

    // ---- 51.49: the routing fact reaches the response ----

    @Test
    fun theInterfaceTheProbeLeftByIsCarriedIntoTheResponse() {
        val hostResult = hostProbeResult(
            ok = true,
            openPorts = listOf(portResult(631, open = true)),
            interfaceOutcome = "bound",
            interfaceName = "wlan0",
            localAddress = "192.168.1.24"
        )
        val response = ProbeHostAddressSupport.buildResponse(
            host = "192.168.1.42",
            requestedPort = 0,
            probeHost = { hostResult },
            probePorts = { emptyList() }
        )

        assertEquals("bound", response["interfaceOutcome"])
        assertEquals("wlan0", response["interfaceName"])
        assertEquals("192.168.1.24", response["localAddress"])
        // Carrying the routing fact does not touch the verdict it explains.
        assertEquals(true, response["reachable"])
    }

    @Test
    fun aProbeThatCouldNotNameAnInterfaceSaysWhyRatherThanReadingAsBound() {
        val hostResult = hostProbeResult(
            ok = true,
            openPorts = emptyList(),
            interfaceOutcome = "unboundNoInterfaces"
        )
        val response = ProbeHostAddressSupport.buildResponse(
            host = "10.1.2.3",
            requestedPort = 0,
            probeHost = { hostResult },
            probePorts = { listOf(adaptiveReport(port = 631, protocol = "closed")) }
        )

        assertEquals("unboundNoInterfaces", response["interfaceOutcome"])
        assertEquals("", response["interfaceName"])
        assertNull(response["localAddress"])
        assertEquals(false, response["reachable"])
    }

    @Test
    fun aReplyWithNoInterfaceBlockCarriesEmptyFieldsRatherThanAClaim() {
        val response = ProbeHostAddressSupport.buildResponse(
            host = "10.1.2.3",
            requestedPort = 0,
            probeHost = { hostProbeResult(ok = true, openPorts = emptyList()) },
            probePorts = { emptyList() }
        )

        assertEquals("", response["interfaceOutcome"])
        assertEquals("", response["interfaceName"])
        assertNull(response["localAddress"])
    }

    // ---- 51.49: a refused port and an unreachable host are different answers ----

    @Test
    fun aRefusedPortAndAnUnreachableHostDoNotComeBackAsTheSameAnswer() {
        val hostResult = hostProbeResult(
            ok = true,
            openPorts = emptyList(),
            portStates = listOf(
                portResult(9100, open = false, state = "refused"),
                portResult(631, open = false, state = "unreachable")
            )
        )
        val response = ProbeHostAddressSupport.buildResponse(
            host = "192.168.1.42",
            requestedPort = 0,
            probeHost = { hostResult },
            probePorts = { emptyList() }
        )

        @Suppress("UNCHECKED_CAST")
        val states = response["portStates"] as List<Map<String, Any?>>
        assertEquals(2, states.size)
        assertEquals("refused", states[0]["state"])
        assertEquals("unreachable", states[1]["state"])
        assertNotEquals(states[0]["state"], states[1]["state"])
        // open keeps its old meaning: neither port is open, so the verdict is unchanged.
        assertEquals(false, states[0]["open"])
        assertEquals(false, states[1]["open"])
        assertEquals(false, response["reachable"])
    }

    // ---- 51.78: three answers, not two ----

    @Test
    fun aRefusedHostIsNotReachableAndASilentOneIsUnknown() {
        val refused = hostProbeResult(
            ok = true,
            openPorts = emptyList(),
            portStates = listOf(portResult(9100, open = false, state = "refused"))
        )
        val answered = ProbeHostAddressSupport.buildResponse(
            host = "192.168.1.42",
            requestedPort = 0,
            probeHost = { refused },
            probePorts = { emptyList() }
        )
        assertEquals(false, answered["reachable"])
        assertEquals("", answered["reachableReason"])

        val silent = hostProbeResult(
            ok = true,
            openPorts = emptyList(),
            portStates = listOf(portResult(9100, open = false, state = "timedOut"))
        )
        val unknown = ProbeHostAddressSupport.buildResponse(
            host = "192.168.1.42",
            requestedPort = 0,
            probeHost = { silent },
            probePorts = { emptyList() }
        )
        assertNull(unknown["reachable"])
        assertTrue(
            "the reply says why it does not know: ${unknown["reachableReason"]}",
            (unknown["reachableReason"] as String).contains("nothing answered")
        )
        assertNotEquals(
            "a refusal and silence must not read the same",
            answered["reachable"],
            unknown["reachable"]
        )
    }

    @Test
    fun aPhoneThatCouldNotSendSaysSoRatherThanBlankingTheHost() {
        val notSent = hostProbeResult(
            ok = true,
            openPorts = emptyList(),
            portStates = listOf(portResult(9100, open = false, state = "couldNotSend"))
        )
        val response = ProbeHostAddressSupport.buildResponse(
            host = "192.168.1.42",
            requestedPort = 0,
            probeHost = { notSent },
            probePorts = { emptyList() }
        )
        assertNull(response["reachable"])
        assertTrue(
            "the reply blames the phone, not the printer: ${response["reachableReason"]}",
            (response["reachableReason"] as String).contains("phone could not send")
        )
    }

    // ---- 51.49: the ports that produced no answer reach the response ----

    @Test
    fun thePortsThatProducedNoAnswerAreCarriedWithTheirState() {
        val hostResult = hostProbeResult(
            ok = true,
            openPorts = emptyList(),
            portStates = listOf(
                portResult(9100, open = false, state = "refused"),
                portResult(8080, open = false, state = "couldNotSend")
            ),
            portFailures = listOf(
                RustNetBridge.PortFailure(port = 9100, state = "refused"),
                RustNetBridge.PortFailure(port = 8080, state = "couldNotSend")
            )
        )
        val response = ProbeHostAddressSupport.buildResponse(
            host = "192.168.1.42",
            requestedPort = 0,
            probeHost = { hostResult },
            probePorts = { emptyList() }
        )

        @Suppress("UNCHECKED_CAST")
        val failures = response["portFailures"] as List<Map<String, Any?>>
        assertEquals(2, failures.size)
        assertEquals(9100, failures[0]["port"])
        assertEquals("refused", failures[0]["state"])
        assertEquals(8080, failures[1]["port"])
        assertEquals("couldNotSend", failures[1]["state"])
    }

    // ---- helpers: fake Rust results (plain data classes, no native calls) ----

    private fun adaptiveReport(
        port: Int = 631,
        protocol: String = "unknown",
        ok: Boolean = true,
        isPrinterRelated: Boolean = false,
        confidence: Int = 0,
        identifiesAsPrinter: Boolean = false,
        adopted: Boolean = false,
        evidence: List<String> = emptyList()
    ): RustNetBridge.AdaptiveProbeResult = RustNetBridge.AdaptiveProbeResult(
        ok = ok,
        host = "fake-host",
        port = port,
        protocol = protocol,
        protocolFamily = "unknown",
        isPrinterRelated = isPrinterRelated,
        confidence = confidence,
        identifiesAsPrinter = identifiesAsPrinter,
        adopted = adopted,
        evidence = evidence
    )

    private fun hostProbeResult(
        ok: Boolean,
        openPorts: List<RustNetBridge.PortProbeResult>,
        detectedProtocols: List<RustNetBridge.ProtocolDetection> = emptyList(),
        classification: String = "Unknown",
        confidenceScore: Int = 0,
        isLikelyPrinter: Boolean = false,
        whyClassified: List<String> = emptyList(),
        interfaceOutcome: String = "",
        interfaceName: String = "",
        localAddress: String? = null,
        portStates: List<RustNetBridge.PortProbeResult> = emptyList(),
        portFailures: List<RustNetBridge.PortFailure> = emptyList()
    ): RustNetBridge.HostProbeResult = RustNetBridge.HostProbeResult(
        ok = ok,
        host = "fake-host",
        openPorts = openPorts,
        detectedProtocols = detectedProtocols,
        classification = classification,
        confidenceScore = confidenceScore,
        isLikelyPrinter = isLikelyPrinter,
        whyClassified = whyClassified,
        interfaceOutcome = interfaceOutcome,
        interfaceName = interfaceName,
        localAddress = localAddress,
        portStates = portStates,
        portFailures = portFailures
    )

    private fun portResult(
        port: Int,
        open: Boolean,
        responseTimeMs: Long = 0L,
        state: String = ""
    ): RustNetBridge.PortProbeResult = RustNetBridge.PortProbeResult(
        host = "fake-host",
        port = port,
        open = open,
        state = state,
        responseTimeMs = responseTimeMs,
        serviceHint = null
    )

    private fun protocolDetection(
        protocol: String,
        detected: Boolean,
        port: Int,
        confidence: Int
    ): RustNetBridge.ProtocolDetection = RustNetBridge.ProtocolDetection(
        protocol = protocol,
        detected = detected,
        port = port,
        confidence = confidence
    )
}
