package com.mtolba.printerhubpro.core

import java.util.Locale

/**
 * Spec §51 — probabilistic identification of devices found on the network.
 *
 * §51.1 is the problem this solves: a device that answers no standard protocol (or
 * only a vendor-private one) disappears from the printer list even though the user
 * can see it on the desk. This layer turns that "unknown device" into either a
 * known printer or a device that is not a printer, using documented signals only.
 *
 * Rules taken literally from the spec:
 *  - §51.2  never one signal: independent layers are collected, each with its own
 *           weight, and the result carries the evidence list it was built from.
 *  - §51.3  every piece of evidence keeps its source and observation time.
 *  - §51.13 confidence is 0..100 from the summed weights, reduced on contradiction.
 *  - §51.14 >= 85 confirmed printer.
 *  - §51.15 50..84 candidate device ("أجهزة محتملة").
 *  - §51.16 < 50 unknown device: listed among the devices on the network only, never
 *           offered as a printer.
 *  - §51.17 a strong signal contradicted by a stronger one lowers the score and both
 *           sides are reported instead of silently picking one.
 *  - §51.27 a device that only answers on 9100 with a printer-vendor MAC is a
 *           candidate, never a confirmed printer.
 *  - §51.28 a device that is not a printer is never presented as one.
 *  - §51.29 a fully unknown device is listed with active verification available and
 *           no claim about its type.
 *
 * Pure Kotlin (no android.* imports) so every rule below is unit-testable on the JVM;
 * the callers own the sockets and only feed what they actually observed.
 */

/** Independent signal families from spec §51.2, each tied to its own row. */
enum class FingerprintLayer(val specRow: String) {
    MAC_OUI("51.4"),
    PROTOCOL("51.5"),
    BANNER("51.6"),
    HTTP("51.7"),
    TLS("51.8"),
    SNMP("51.9"),
    MDNS("51.10"),
    SSDP("51.11"),
    NAMING("51.12")
}

/** The three states spec §51.14/§51.15/§51.16 require the UI to distinguish. */
enum class DeviceBand(val arabicLabel: String) {
    CONFIRMED_PRINTER("طابعة مؤكدة"),
    PRINTER_CANDIDATE("جهاز محتمل"),
    UNKNOWN_DEVICE("جهاز غير معروف")
}

/** One observation, kept with its source and time (§51.3) so it can be shown (§51.22). */
data class FingerprintEvidence(
    val layer: FingerprintLayer,
    val source: String,
    val claim: String,
    val weight: Int,
    val observedAtMs: Long
)

/** Everything the caller actually observed. Unobserved signals stay empty/false. */
data class FingerprintSignals(
    val ip: String = "",
    val observedAtMs: Long = 0,
    /** Vendor resolved from the MAC OUI table (§51.4); empty when no MAC is available. */
    val macVendor: String = "",
    val macAddress: String = "",
    val openPorts: List<Int> = emptyList(),
    /** Ports that answered with meaningful data, not merely accepted a connection. */
    val respondingPorts: List<Int> = emptyList(),
    /** IPP Get-Printer-Attributes answered (§51.5/§51.18 read-only probe). */
    val ippAttributesAnswered: Boolean = false,
    /** A passive greeting on the raw channel carried a PJL/JetDirect marker (§51.6). */
    val rawGreetingHasPjl: Boolean = false,
    /** LPD answered the read-only status probe with its single-byte ack (§51.5). */
    val lpdAcked: Boolean = false,
    /** Active verification only: PJL INFO ID answered (§51.6). */
    val pjlInfoIdModel: String = "",
    val httpTitle: String = "",
    val httpServer: String = "",
    val httpBodyHasPrinterKeywords: Boolean = false,
    /** Subject CN / O of the certificate the device presented (§51.8). */
    val tlsCommonName: String = "",
    val tlsOrganization: String = "",
    val snmpSysDescr: String = "",
    val snmpHrDeviceDescr: String = "",
    val snmpPrinterName: String = "",
    val snmpModel: String = "",
    /** Service types that actually answered mDNS (§51.10). */
    val mdnsServiceTypes: List<String> = emptyList(),
    val mdnsTxtModel: String = "",
    val ssdpManufacturer: String = "",
    val ssdpModelName: String = "",
    val ssdpDeviceType: String = "",
    val reverseDnsName: String = "",
    /** Vendor/model tokens found in any identity text. */
    val vendorTokens: List<String> = emptyList(),
    /** Tokens that point at something that is not a printer (§51.17/§51.28). */
    val nonPrinterTokens: List<String> = emptyList()
)

data class FingerprintVerdict(
    val confidence: Int,
    val band: DeviceBand,
    val evidence: List<FingerprintEvidence>,
    val contradictions: List<String>,
    val looksLikeNonPrinter: Boolean
) {
    /** §51.23: the one action this state allows — print for confirmed. */
    val isConfirmedPrinter: Boolean get() = band == DeviceBand.CONFIRMED_PRINTER

    /** §51.15/§51.29: active verification is the action for anything not confirmed. */
    val needsActiveVerification: Boolean get() = band != DeviceBand.CONFIRMED_PRINTER

    /** §51.16/§51.28: never offer to print from an unknown or non-printer device. */
    val mayBeOfferedForPrinting: Boolean
        get() = band != DeviceBand.UNKNOWN_DEVICE && !looksLikeNonPrinter
}

object DiscoveryFingerprint {

    /** §51.14 */
    const val CONFIRMED_THRESHOLD = 85

    /** §51.15 / §51.16 boundary. */
    const val CANDIDATE_THRESHOLD = 50

    /**
     * §51.2: a verdict built from a single signal family can never be "confirmed",
     * so the score is capped just under the confirmed threshold.
     */
    const val MAX_SCORE_WITHOUT_CROSS_LAYER = CONFIRMED_THRESHOLD - 1

    /** §51.17: contradiction discount applied to the summed weight. */
    const val CONTRADICTION_PENALTY = 40

    private val PRINTER_SERVICE_TYPES = listOf(
        "_ipp", "_ipps", "_pdl-datastream", "_printer", "_scanner", "_uscan"
    )

    private val NON_PRINTER_MARKERS = listOf(
        "camera", "ipcam", "nvr", "dvr", "router", "gateway", "access point",
        "switch", "nas", "file server", "file-server", "smart tv", "television",
        "speaker", "thermostat"
    )

    private val PRINTER_MARKERS = listOf(
        "printer", "print server", "laserjet", "officejet", "deskjet", "pagewide",
        "imagerunner", "imageclass", "bizhub", "workcentre", "versalink",
        "ecotank", "workforce", "mfc-", "hl-", "dcp-", "lbp", "pixma",
        "laserwriter", "xerox", "kyocera", "lexmark", "ricoh", "brother",
        "canon", "epson", "hp ", "hewlett", "samsung", "konica", "minolta",
        "sharp", "toshiba", "oki", "zebra", "citizen", "bixolon", "godex"
    )

    /**
     * §51.2/§51.13: evaluate every signal the caller observed and return the score,
     * the band, the evidence list and any contradiction.
     */
    fun evaluate(signals: FingerprintSignals): FingerprintVerdict {
        val at = signals.observedAtMs
        val evidence = mutableListOf<FingerprintEvidence>()

        // --- §51.4 MAC OUI: strongest signal because it exists even when the device
        // answers nothing, but on its own it never confirms a printer (§51.27).
        if (signals.macVendor.isNotBlank()) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.MAC_OUI,
                source = "MAC OUI ${signals.macAddress.ifBlank { "(address not readable)" }}",
                claim = "Vendor ${signals.macVendor} owns this MAC prefix (printer vendor)",
                weight = 30,
                observedAtMs = at
            )
        }

        // --- §51.5 open ports and response pattern: a listening port is a prior, not proof.
        val printPorts = signals.openPorts.filter { it in PRINT_PORTS }
        val printPortAnswered = signals.respondingPorts.any { it in PRINT_PORTS }
        val onlyPortPrior = printPorts.isNotEmpty() && !printPortAnswered &&
            !signals.ippAttributesAnswered && !signals.lpdAcked && !signals.rawGreetingHasPjl
        if (printPorts.isNotEmpty()) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.PROTOCOL,
                source = "TCP connect on ${printPorts.joinToString(",")}",
                claim = if (printPortAnswered) {
                    "Print-range ports accept a connection and answered"
                } else {
                    "Print-range ports accept a connection only (no protocol response yet)"
                },
                weight = if (onlyPortPrior) 25 else 30,
                observedAtMs = at
            )
        }
        if (signals.ippAttributesAnswered) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.PROTOCOL,
                source = "IPP Get-Printer-Attributes (read-only)",
                claim = "Device answered IPP printer attributes",
                weight = 55,
                observedAtMs = at
            )
        }
        if (signals.lpdAcked) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.PROTOCOL,
                source = "LPD status probe 0x01 (read-only)",
                claim = "LPD answered the queue-status probe",
                weight = 25,
                observedAtMs = at
            )
        }

        // --- §51.6 banner / PJL identity.
        if (signals.rawGreetingHasPjl) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.BANNER,
                source = "Passive greeting on the raw channel",
                claim = "Greeting carried a PJL/JetDirect marker",
                weight = 40,
                observedAtMs = at
            )
        }
        if (signals.pjlInfoIdModel.isNotBlank()) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.BANNER,
                source = "PJL INFO ID (active verification, read-only)",
                claim = "Device identified itself as ${signals.pjlInfoIdModel}",
                weight = 40,
                observedAtMs = at
            )
        }

        // --- §51.7 HTTP identity: title, Server header, printer wording in the page.
        val titleHasModel = containsAny(signals.httpTitle, PRINTER_MARKERS)
        if (signals.httpTitle.isNotBlank() && titleHasModel) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.HTTP,
                source = "HTTP page title",
                claim = "Title \"${signals.httpTitle.take(60)}\" names a printer family",
                weight = 18,
                observedAtMs = at
            )
        }
        if (signals.httpServer.isNotBlank() && containsAny(signals.httpServer, PRINTER_MARKERS)) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.HTTP,
                source = "HTTP Server header",
                claim = "Server header \"${signals.httpServer.take(60)}\" names a printer stack",
                weight = 12,
                observedAtMs = at
            )
        }
        if (signals.httpBodyHasPrinterKeywords) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.HTTP,
                source = "HTTP page body",
                claim = "Page content carries printer wording",
                weight = 10,
                observedAtMs = at
            )
        }

        // --- §51.8 certificate subject.
        val certText = "${signals.tlsCommonName} ${signals.tlsOrganization}".trim()
        if (certText.isNotBlank() && containsAny(certText, PRINTER_MARKERS)) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.TLS,
                source = "TLS certificate subject",
                claim = "Certificate CN/O \"${certText.take(60)}\" names a printer vendor or family",
                weight = 15,
                observedAtMs = at
            )
        }

        // --- §51.9 SNMP identity: the most precise source.
        val snmpIdentity = listOf(
            signals.snmpSysDescr, signals.snmpHrDeviceDescr,
            signals.snmpPrinterName, signals.snmpModel
        ).filter { it.isNotBlank() }
        if (snmpIdentity.isNotEmpty()) {
            val named = snmpIdentity.any { containsAny(it, PRINTER_MARKERS) } ||
                signals.snmpPrinterName.isNotBlank()
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.SNMP,
                source = "SNMP sysDescr/hrDeviceDescr/prtGeneralPrinterName",
                claim = if (named) {
                    "Device reports printer identity: ${snmpIdentity.first().take(60)}"
                } else {
                    "Device reports SNMP identity: ${snmpIdentity.first().take(60)}"
                },
                weight = if (named) 30 else 12,
                observedAtMs = at
            )
        }
        if (signals.snmpModel.isNotBlank()) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.SNMP,
                source = "SNMP model field",
                claim = "Model reported as ${signals.snmpModel.take(60)}",
                weight = 10,
                observedAtMs = at
            )
        }

        // --- §51.10 mDNS service types and TXT.
        val printingTypes = signals.mdnsServiceTypes.filter { type ->
            PRINTER_SERVICE_TYPES.any { marker -> type.lowercase(Locale.US).contains(marker) }
        }
        if (printingTypes.isNotEmpty()) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.MDNS,
                source = "mDNS ${printingTypes.joinToString(",")}",
                claim = "Device advertises printing services (${printingTypes.joinToString(", ")})",
                weight = 25,
                observedAtMs = at
            )
        }
        if (signals.mdnsTxtModel.isNotBlank()) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.MDNS,
                source = "mDNS TXT record",
                claim = "TXT names the model as ${signals.mdnsTxtModel.take(60)}",
                weight = 8,
                observedAtMs = at
            )
        }

        // --- §51.11 SSDP/UPnP description.
        val ssdpType = signals.ssdpDeviceType.lowercase(Locale.US)
        if (ssdpType.contains("printer") || ssdpType.contains("print")) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.SSDP,
                source = "SSDP device description",
                claim = "UPnP device type ${signals.ssdpDeviceType.take(60)}",
                weight = 25,
                observedAtMs = at
            )
        }
        val ssdpIdentity = "${signals.ssdpManufacturer} ${signals.ssdpModelName}".trim()
        if (ssdpIdentity.isNotBlank() && containsAny(ssdpIdentity, PRINTER_MARKERS)) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.SSDP,
                source = "SSDP manufacturer/modelName",
                claim = "UPnP description names ${ssdpIdentity.take(60)}",
                weight = 10,
                observedAtMs = at
            )
        }

        // --- §51.12 naming patterns.
        if (signals.reverseDnsName.isNotBlank() && containsAny(signals.reverseDnsName, PRINTER_MARKERS)) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.NAMING,
                source = "Reverse DNS / hostname",
                claim = "Hostname ${signals.reverseDnsName.take(60)} follows a printer naming pattern",
                weight = 8,
                observedAtMs = at
            )
        }

        // --- §51.17 contradictions: a signal saying "something else" against printer signals.
        val contradictions = mutableListOf<String>()
        val contradictionHaystack = listOf(
            signals.httpTitle, signals.httpServer, signals.snmpSysDescr,
            signals.ssdpDeviceType, signals.reverseDnsName
        ).joinToString(" ").lowercase(Locale.US)
        val nonPrinterSignals = (
            signals.nonPrinterTokens.filter { it.isNotBlank() } +
                NON_PRINTER_MARKERS.filter { contradictionHaystack.contains(it) }
            ).distinct()

        val strongPrinterEvidence = signals.ippAttributesAnswered || signals.lpdAcked ||
            signals.rawGreetingHasPjl || signals.pjlInfoIdModel.isNotBlank() ||
            printingTypes.isNotEmpty() || ssdpType.contains("printer")

        nonPrinterSignals.forEach { token ->
            contradictions += "Signal points at \"$token\" instead of a printer"
        }

        val layers = evidence.map { it.layer }.distinct()
        var score = evidence.sumOf { it.weight }

        // §51.17: the contradiction is shown and the score is reduced, never silently resolved.
        if (contradictions.isNotEmpty()) {
            score -= CONTRADICTION_PENALTY * contradictions.size
        }

        // §51.2: one layer alone is never enough for "confirmed".
        val cappedBySingleLayer = layers.size < 2
        if (cappedBySingleLayer && score > MAX_SCORE_WITHOUT_CROSS_LAYER) {
            score = MAX_SCORE_WITHOUT_CROSS_LAYER
        }

        // §51.27: a port prior plus a printer-vendor MAC is a candidate, never confirmed.
        val cappedByPortPriorOnly = onlyPortPrior && !strongPrinterEvidence
        if (cappedByPortPriorOnly && score > MAX_SCORE_WITHOUT_CROSS_LAYER) {
            score = MAX_SCORE_WITHOUT_CROSS_LAYER
        }

        score = score.coerceIn(0, 100)

        // §51.28: identified as something else, with nothing strong saying printer.
        val looksLikeNonPrinter = contradictions.isNotEmpty() && !strongPrinterEvidence

        val band = when {
            score >= CONFIRMED_THRESHOLD && !looksLikeNonPrinter -> DeviceBand.CONFIRMED_PRINTER
            score >= CANDIDATE_THRESHOLD && !looksLikeNonPrinter -> DeviceBand.PRINTER_CANDIDATE
            else -> DeviceBand.UNKNOWN_DEVICE
        }

        return FingerprintVerdict(
            confidence = score,
            band = band,
            evidence = evidence,
            contradictions = contradictions,
            looksLikeNonPrinter = looksLikeNonPrinter
        )
    }

    private val PRINT_PORTS = listOf(631, 9100, 9101, 9102, 9103, 9104, 9105, 9106, 9107, 515, 1515, 2515, 20515)

    private fun containsAny(text: String, markers: List<String>): Boolean {
        if (text.isBlank()) return false
        val lower = text.lowercase(Locale.US)
        return markers.any { lower.contains(it) }
    }

    /**
     * §51.21: the card shows the classification in plain words. Returns the label the
     * user reads, plus the confidence, so no number is shown without its meaning.
     */
    fun bandLabel(verdict: FingerprintVerdict): String {
        if (verdict.looksLikeNonPrinter) return "ليس طابعة"
        return verdict.band.arabicLabel
    }

    /** §51.21: one short line for the device card. */
    fun summaryLine(verdict: FingerprintVerdict): String {
        val label = bandLabel(verdict)
        val layers = verdict.evidence.map { it.layer }.distinct().size
        val base = "$label — ثقة ${verdict.confidence}% من $layers إشارة مستقلة"
        return if (verdict.contradictions.isEmpty()) {
            base
        } else {
            "$base (تعارض: ${verdict.contradictions.size})"
        }
    }

    /**
     * §51.3/§51.22: the evidence is stored in the printer profile with its source and
     * time, so it can be shown on request and never re-collected blindly.
     */
    fun evidenceJson(verdict: FingerprintVerdict): String {
        val items = verdict.evidence.joinToString(",") { item ->
            "{\"layer\":\"${escape(item.layer.name)}\",\"specRow\":\"${escape(item.layer.specRow)}\"," +
                "\"source\":\"${escape(item.source)}\",\"claim\":\"${escape(item.claim)}\"," +
                "\"weight\":${item.weight},\"observedAtMs\":${item.observedAtMs}}"
        }
        val conflicts = verdict.contradictions.joinToString(",") { "\"${escape(it)}\"" }
        return "{\"confidence\":${verdict.confidence},\"band\":\"${verdict.band.name}\"," +
            "\"label\":\"${escape(bandLabel(verdict))}\",\"evidence\":[$items]," +
            "\"contradictions\":[$conflicts]}"
    }

    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
        .replace("\r", " ")
}
