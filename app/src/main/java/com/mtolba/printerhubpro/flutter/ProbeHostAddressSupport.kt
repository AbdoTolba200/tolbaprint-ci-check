package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.nativecore.PrinterAdoption
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.util.Locale

/**
 * Pure (Android-free) logic behind the `probeHostAddress` bridge method
 * (Manual Add Printer "test connection" button).
 *
 * The handler in FlutterFrontendActivity injects the two Rust calls as lambdas
 * so this object stays unit-testable without the native runtime or Android
 * framework: every field in the produced map is derived from what
 * [RustNetBridge.probeHost] / [RustNetBridge.adaptiveProbeMany] actually
 * returned, never invented.
 *
 * Probe strategy (mirrors PrinterRepository.scanNow's adaptive-discovery flow):
 *  - a host-level probe via `RustNetBridge.probeHost(host, "balanced", timeoutMs)`
 *    (the same default profile used by the discovery engine), and
 *  - behavioral adaptive probes over the candidate ports: the user-specified
 *    endpoint port first (when > 0), then the printer defaults 631/9100/515.
 */
object ProbeHostAddressSupport {
    /** Default per-probe timeout for the manual "test connection" flow. */
    const val DEFAULT_TIMEOUT_MS = 1500

    /** Same default port-scan profile the discovery flow uses. */
    const val HOST_PROBE_PROFILE = "balanced"

    /** Adaptive-probe protocol labels that mean "nothing answered" (port closed / host unreachable). */
    private val NO_SERVICE_LABELS = setOf("closed", "unreachable", "unknown")

    /**
     * Ports guaranteed to be behaviorally probed: the requested endpoint port
     * first (when > 0), then the standard printer ports 631/9100/515, de-duplicated,
     * capped at 4 entries — the same candidate list PrinterRepository.scanNow uses.
     */
    fun candidatePorts(requestedPort: Int): List<Int> = buildList {
        add(requestedPort.takeIf { it > 0 })
        add(631)
        add(9100)
        add(515)
    }.filterNotNull().distinct().take(4)

    /**
     * True only when the adaptive probe actually spoke to a service on the port.
     * `closed`/`unreachable`/`unknown` are the Rust side's labels for "nothing
     * answered"; anything else is a real behavioral classification.
     */
    fun isAdaptivePortOpen(report: RustNetBridge.AdaptiveProbeResult): Boolean =
        report.ok && report.protocol.trim().lowercase(Locale.US) !in NO_SERVICE_LABELS

    /**
     * Same adoption rule as PrinterRepository.scanNow, through the one shared selector: the
     * report Rust marked adopted ([RustNetBridge.AdaptiveProbeResult.adopted]) is the one a
     * row is built from. Confidence and printer-relatedness are not read here at all.
     */
    fun bestPrinterReport(
        reports: List<RustNetBridge.AdaptiveProbeResult>
    ): RustNetBridge.AdaptiveProbeResult? = PrinterAdoption.adopted(reports)

    /**
     * Builds the probeHostAddress response map from the two Rust results.
     *
     * Response keys: ok, host, requestedPort, probedPorts, reachable,
     * isPrinterRelated, confidence, protocols, classification, evidence,
     * openPorts, portStates, probeErrors, interfaceOutcome, interfaceName, localAddress,
     * reachable, reachableReason.
     * Probe infrastructure failures (e.g. missing Rust
     * runtime) are reported in `probeErrors` and never silently swallowed;
     * evidence strings are passed through from Rust verbatim.
     *
     * @param probeHost  lambda invoking RustNetBridge.probeHost
     * @param probePorts lambda invoking RustNetBridge.adaptiveProbeMany over the candidate ports
     */
    fun buildResponse(
        host: String,
        requestedPort: Int,
        probeHost: () -> RustNetBridge.HostProbeResult,
        probePorts: (List<Int>) -> List<RustNetBridge.AdaptiveProbeResult>
    ): Map<String, Any?> {
        val probedPorts = candidatePorts(requestedPort)
        val probeErrors = mutableListOf<String>()
        val hostResult = runCatching { probeHost() }
            .onFailure { error -> probeErrors.add("hostProbe: ${error.message ?: error.javaClass.simpleName}") }
            .getOrNull()
        val reports = runCatching { probePorts(probedPorts) }
            .onFailure { error -> probeErrors.add("adaptiveProbe: ${error.message ?: error.javaClass.simpleName}") }
            .getOrDefault(emptyList())

        val evidence = buildList {
            hostResult?.whyClassified?.let { addAll(it) }
            reports.forEach { report -> addAll(report.evidence) }
        }
        val protocols = buildList {
            hostResult?.detectedProtocols?.filter { it.detected }?.forEach { add(it.protocol) }
            reports.filter { isAdaptivePortOpen(it) }.forEach { add(it.protocol) }
        }.map { it.trim().uppercase(Locale.US) }.filter { it.isNotBlank() }.distinct()

        val best = bestPrinterReport(reports)
        // 51.78: three answers, not two. True a port answered; false the host answered and refused
        // every port asked; null nothing answered or the phone could not send, with
        // reachableReason saying which. The facts are already here: the port reply carries a state
        // per port since 51.49, and the adaptive probe already labels a refusal "closed" and
        // silence "unreachable", so the two were distinguishable one line away all along.
        val portStates = hostResult?.portStates ?: emptyList()
        val anyOpen = (hostResult?.openPorts?.any { it.open } ?: false) ||
            reports.any { isAdaptivePortOpen(it) }
        val answeredAndRefused = portStates.any { it.state == "refused" } ||
            reports.any { it.protocol.trim().lowercase(Locale.US) == "closed" }
        val reachable: Boolean? = when {
            anyOpen -> true
            answeredAndRefused -> false
            else -> null
        }
        val reachableReason = when {
            reachable != null -> ""
            portStates.isNotEmpty() && portStates.all { it.state == "couldNotSend" } ->
                "the phone could not send: no connection left this device"
            portStates.isEmpty() -> "no port was asked"
            else -> "nothing answered on any port asked"
        }

        return linkedMapOf(
            // ok = the host-level probe ran and returned a verdict (Rust executed).
            // A closed/unreachable host still yields ok=true with reachable=false.
            "ok" to (hostResult?.ok == true),
            "host" to host,
            "requestedPort" to requestedPort,
            "probedPorts" to probedPorts,
            "reachable" to reachable,
            "reachableReason" to reachableReason,
            // Doc 08 / doc 12 step 4: printer-relatedness is claimed from a verdict, never
            // from the presence of a report. The host-level band is Rust's fingerprint
            // verdict; the per-port side is the adopted report and nothing else. A port that
            // answered without identifying it contributes no claim and no number.
            "isPrinterRelated" to ((hostResult?.isLikelyPrinter ?: false) || best != null),
            "confidence" to maxOf(
                hostResult?.confidenceScore ?: 0,
                best?.confidence ?: 0
            ),
            "protocols" to protocols,
            // scanNow adoption rule: an evidence-backed printer finding on the probed
            // ports wins; otherwise the host-level classification passes through.
            "classification" to (
                best?.protocol?.uppercase(Locale.US)
                    ?: hostResult?.classification?.takeIf { it.isNotBlank() }
                    ?: "Unknown"
                ),
            "evidence" to evidence,
            // Rust's PortProber only reports ports where the TCP connect succeeded.
            "openPorts" to (hostResult?.openPorts?.map { port ->
                linkedMapOf(
                    "port" to port.port,
                    "open" to port.open,
                    "responseTimeMs" to port.responseTimeMs,
                    "serviceHint" to (port.serviceHint ?: "")
                )
            } ?: emptyList<Map<String, Any?>>()),
            "probeErrors" to probeErrors.toList(),
            // 51.49: every port asked, with the state its connect reached. A refused port and an
            // unreachable host were the same absence in `openPorts`; here they are two answers.
            "portStates" to (hostResult?.portStates ?: emptyList()).map { port ->
                linkedMapOf(
                    "port" to port.port,
                    "state" to port.state,
                    "open" to port.open,
                    "responseTimeMs" to port.responseTimeMs,
                    "serviceHint" to (port.serviceHint ?: "")
                )
            },
            // 51.49: the ports that produced no answer, as facts (port and state). The sentence
            // for each is built where the app words its strings, so this map never carries a
            // half-sentence from Rust or a fixed language.
            "portFailures" to (hostResult?.portFailures ?: emptyList()).map { failure ->
                linkedMapOf("port" to failure.port, "state" to failure.state)
            },
            // 51.49: how the probe was routed, in the engine's own words. Without this a person
            // who gets "nothing answered" cannot tell a subnet no interface sits on from a port
            // that is simply closed, and the only difference left is the wording of an error.
            // A reply without the block carries an empty outcome and a null address, never a claim.
            "interfaceOutcome" to (hostResult?.interfaceOutcome ?: ""),
            "interfaceName" to (hostResult?.interfaceName ?: ""),
            "localAddress" to hostResult?.localAddress
        )
    }
}
