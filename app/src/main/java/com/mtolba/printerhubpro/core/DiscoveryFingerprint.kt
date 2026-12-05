package com.mtolba.printerhubpro.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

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
    NAMING("51.12"),
    /** 51.7: a favicon digest that matched a vendor entry in the catalog table. */
    FAVICON("51.7"),
    /** 51.24: the user's own correction, kept as evidence like any other signal. */
    USER_CORRECTION("51.24")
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
    /**
     * §51.7: the digest of the icon the device actually served, when one was fetched, and the
     * vendor the catalog table resolved it to. Both stay empty when nothing was fetched or the
     * catalog carries no matching entry - an unrecognised hash is no signal, not a weak one.
     */
    val faviconHash: String = "",
    val faviconVendor: String = "",
    /** 51.24: the model the user typed for this device (kept on this phone). Empty when none. */
    val manualModel: String = "",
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
    /** 51.10: the page-description languages the TXT record advertises ("pdl"). */
    val mdnsTxtPdl: List<String> = emptyList(),
    /** 51.10: the TXT "note"/"notes" text. Identity text only, never evidence on its own. */
    val mdnsTxtNote: String = "",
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

    /**
     * §51.23: exactly one action per state - print for confirmed, verify for a candidate,
     * ignore for an unknown or a device that is not a printer. One value, so a card can
     * never show two buttons for the same state.
     */
    val primaryAction: DeviceAction
        get() = when {
            looksLikeNonPrinter -> DeviceAction.IGNORE
            band == DeviceBand.CONFIRMED_PRINTER -> DeviceAction.PRINT
            band == DeviceBand.PRINTER_CANDIDATE -> DeviceAction.VERIFY
            else -> DeviceAction.IGNORE
        }
}

/** §51.23: the single action a device in a given state offers. */
enum class DeviceAction { PRINT, VERIFY, IGNORE }

/**
 * §51.29: whether a host appears in the "devices on the network" list, and in which state.
 *
 * The rule, in one sentence: a host that showed no sign of life at all - no ping answer, no
 * open port, no service hint, no evidence - is not listed, because nothing was observed to
 * list; anything that answered in any way is listed with the state its own evidence supports,
 * and an unknown device is listed as unknown rather than hidden or promoted.
 */
enum class DeviceListing { HIDDEN, LISTED_UNKNOWN, LISTED_CANDIDATE, LISTED_CONFIRMED }

/**
 * 51.24: a classification the user corrected by hand. It is kept with its date, it is
 * shown as its own evidence line, and it only ever describes the one saved printer it
 * was made on, because 51.26 forbids treating one correction as a general truth.
 */
data class UserCorrection(
    val kindLabel: String = "",
    val correctedAtMs: Long = 0L
) {
    val band: DeviceBand?
        get() = DeviceBand.values().firstOrNull { it.arabicLabel == kindLabel.trim() }

    val isValid: Boolean get() = band != null && correctedAtMs > 0L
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

    /**
     * 51.12: the default hostname each vendor ships its printers with. A device that has not
     * answered anything can still name its maker in its own hostname, which is a real signal
     * and not a guess - every pattern below is one the vendor itself assigns.
     */
    private val VENDOR_HOSTNAME_PATTERNS: List<Pair<String, List<String>>> = listOf(
        "HP" to listOf("npi", "hp-", "hp_"),
        "Brother" to listOf("brn", "brw", "brn-", "brother"),
        "Canon" to listOf("canon", "imagerunner", "imageclass"),
        "Epson" to listOf("epson", "epson-"),
        "Xerox" to listOf("xrx", "xerox", "versalink"),
        "Ricoh" to listOf("ricoh", "ricoh-"),
        "Kyocera" to listOf("km_", "kyocera", "taskalfa"),
        "Lexmark" to listOf("lexmark", "lex-"),
        "Konica Minolta" to listOf("kmb", "konica", "bizhub"),
        "Samsung" to listOf("samsung", "sec-"),
        "Zebra" to listOf("zebra", "zt-", "zbr"),
        "OKI" to listOf("oki", "oki-")
    )

    /** 51.12: the vendor a hostname names, or "" when it names none. */
    fun vendorFromHostname(hostname: String): String {
        val host = hostname.trim().lowercase(Locale.US).substringBefore('.')
        if (host.isBlank()) return ""
        return VENDOR_HOSTNAME_PATTERNS.firstOrNull { (_, markers) ->
            markers.any { marker -> host.startsWith(marker) || host.contains("-$marker") }
        }?.first.orEmpty()
    }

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
        // --- §51.7 favicon hash: an additional indicator, never the only one.
        // The vendor comes from the catalog table and the digest from the icon bytes the device
        // served; with no catalog entry there is no match, so nothing is added and nothing shows.
        if (signals.faviconHash.isNotBlank() && signals.faviconVendor.isNotBlank()) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.FAVICON,
                source = "Favicon hash (catalog match)",
                claim = "Icon hash ${signals.faviconHash.take(12)} matches the ${signals.faviconVendor} icon in the catalog",
                weight = 6,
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

        // --- §51.24 the model the user typed. Listed as the user's own statement, with a small weight,
        // and never worth a printer protocol that answered: the evidence list says who said it.
        if (signals.manualModel.isNotBlank()) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.USER_CORRECTION,
                source = "طراز أدخله المستخدم",
                claim = "المستخدم ذكر أن الطراز: ${signals.manualModel.take(60)}",
                weight = 10,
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
        if (signals.mdnsTxtPdl.isNotEmpty()) {
            // 51.10: the device states the languages it speaks. This is its own statement,
            // weaker than a probe that answered, so it is worth less than protocol evidence.
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.MDNS,
                source = "mDNS TXT record (pdl)",
                claim = "TXT names the supported languages as ${signals.mdnsTxtPdl.joinToString(", ").take(60)}",
                weight = 8,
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
            // §51.11: the device declaring urn:...:device:Printer:1 is its own statement,
            // so it reaches the candidate band on its own. It still cannot be confirmed:
            // §51.2 caps a single layer below CONFIRMED_THRESHOLD, and §51.5 says a
            // self-description is identity, not a printing protocol that answered.
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.SSDP,
                source = "SSDP device description",
                claim = "UPnP device type ${signals.ssdpDeviceType.take(60)}",
                weight = 50,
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
        // The name source is the hostname the device answers to (reverse DNS, or the mDNS hostname
        // the device advertises), never a DHCP lease: an app cannot read another host's DHCP
        // leases without root, so the evidence says what it actually used.
        if (signals.reverseDnsName.isNotBlank() && containsAny(signals.reverseDnsName, PRINTER_MARKERS)) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.NAMING,
                source = "Reverse DNS / mDNS hostname",
                claim = "Hostname ${signals.reverseDnsName.take(60)} follows a printer naming pattern (the name the device answers to, not a DHCP lease)",
                weight = 8,
                observedAtMs = at
            )
        }
        // 51.12: a hostname that follows one vendor's default scheme names that vendor even
        // when the device answered nothing else.
        val hostnameVendor = vendorFromHostname(signals.reverseDnsName)
        if (hostnameVendor.isNotBlank()) {
            evidence += FingerprintEvidence(
                layer = FingerprintLayer.NAMING,
                source = "Vendor hostname pattern",
                claim = "Hostname ${signals.reverseDnsName.take(60)} follows the $hostnameVendor default naming scheme",
                weight = 7,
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
                NON_PRINTER_MARKERS.filter { containsNonPrinterMarker(contradictionHaystack, it) }
            ).distinct()

        // 51.17: the printer side is named too, so the two signals that disagree are shown
        // together instead of one of them silently winning.
        val printerSide = buildList {
            if (signals.ippAttributesAnswered) add("IPP attributes answered")
            if (signals.lpdAcked) add("LPD acknowledged")
            if (signals.rawGreetingHasPjl) add("PJL greeting on the raw channel")
            if (signals.pjlInfoIdModel.isNotBlank()) add("PJL INFO ID ${signals.pjlInfoIdModel.take(40)}")
            if (printingTypes.isNotEmpty()) add("mDNS ${printingTypes.first()}")
            if (ssdpType.contains("printer")) add("SSDP device type ${ssdpType.take(40)}")
            if (signals.vendorTokens.isNotEmpty()) add("vendor token \"${signals.vendorTokens.first()}\"")
        }
        val strongPrinterEvidence = printerSide.isNotEmpty()

        nonPrinterSignals.forEach { token ->
            contradictions += if (strongPrinterEvidence) {
                "Contradiction: the identity text says \"$token\", but ${printerSide.first()} points the other way"
            } else {
                "Contradiction: the identity text says \"$token\", and nothing on the printer side answered"
            }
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

    /** Ports the LAN probe asks the adaptive probe about (§51.5 non-standard print ports). */
    val PROTOCOL_PROBE_PORTS: List<Int> = listOf(
        631, 9100, 9101, 9102, 9103, 9104, 9105, 9106, 9107, 515, 1515, 2515, 20515
    )

    private val MDNS_MODEL_KEYS = listOf("ty", "product", "model", "mdl", "usb_mdl")

    /**
     * 51.10: the spec lists model, notes and supported protocols as the TXT fields worth
     * reading. "pdl" is the languages the device says it speaks; "note"/"notes" is free
     * text a person typed at the printer, so it is identity text (it can name the vendor or
     * a non-printer) and never evidence by itself.
     */
    private val MDNS_PDL_KEYS = listOf("pdl", "pdl-datastream", "document-format")
    private val MDNS_NOTE_KEYS = listOf("note", "notes", "description")

    private val HTTP_PRINTER_KEYWORDS = listOf(
        "printer", "laserjet", "officejet", "deskjet", "pagewide", "imagerunner",
        "imageclass", "bizhub", "workcentre", "ecotank", "workforce", "pixma",
        "laserwriter", "kyocera", "lexmark", "xerox", "brother", "canon", "epson"
    )

    /**
     * Builds the §51 signal set from what a LAN probe actually observed. Pure on
     * purpose: the caller owns the sockets, every rule below stays testable.
     */
    fun signalsFromProbe(
        ip: String,
        observedAtMs: Long,
        openPorts: List<Int>,
        httpAnswered: Boolean,
        web80: Boolean,
        web443: Boolean,
        snmpAnswered: Boolean,
        protocol: String,
        protocolConfidence: Int,
        protocolBanner: String,
        httpTitle: String,
        httpServer: String,
        httpBody: String,
        snmpSysDescr: String,
        snmpModel: String,
        snmpPrinterName: String,
        snmpHrDeviceDescr: String = "",
        macAddress: String,
        macVendor: String,
        mdnsServiceType: String,
        mdnsTxtRecords: List<String>,
        reverseDnsName: String,
        pjlInfoIdModel: String = "",
        tlsCommonName: String = "",
        tlsOrganization: String = "",
        ssdpManufacturer: String = "",
        ssdpModelName: String = "",
        ssdpDeviceType: String = "",
        /**
         * §51.7: the digest of the icon the caller fetched from the device, and the vendor the
         * catalog table resolved it to. Optional, because most scans never fetch an icon; both
         * stay empty and the favicon signal is simply absent.
         */
        faviconHash: String = "",
        faviconVendor: String = "",
        /** 51.24: the model the user typed for this device, or empty. It is evidence the user gave, not something the device reported. */
        manualModel: String = ""
    ): FingerprintSignals {
        val proto = protocol.lowercase(Locale.US)
        val strongProtocol = protocolConfidence >= 60
        val bodyText = httpBody.lowercase(Locale.US)
        val txtModel = mdnsTxtRecords
            .mapNotNull { entry ->
                val key = entry.substringBefore('=', "").trim().lowercase(Locale.US)
                val value = entry.substringAfter('=', "").trim()
                if (value.isBlank() || key !in MDNS_MODEL_KEYS) null else value
            }
            .firstOrNull()
            .orEmpty()
        // 51.10: pdl is a comma-separated language list; note is free text.
        val txtPdl = mdnsTxtRecords
            .firstOrNull { entry ->
                entry.substringBefore('=', "").trim().lowercase(Locale.US) in MDNS_PDL_KEYS
            }
            ?.substringAfter('=', "")
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val txtNote = mdnsTxtRecords
            .firstOrNull { entry ->
                entry.substringBefore('=', "").trim().lowercase(Locale.US) in MDNS_NOTE_KEYS
            }
            ?.substringAfter('=', "")
            ?.trim()
            .orEmpty()
        val responding = buildList {
            if (httpAnswered) {
                if (web80) add(80)
                if (web443) add(443)
            }
            if (snmpAnswered) add(161)
        }
        // §51.17/§51.28: the tokens that actually appeared in the text this scan read, named
        // instead of hidden behind a boolean, so a contradiction can say which token it saw
        // and the card can name the vendor words it matched. Only text that was read counts.
        val identityHaystack = listOf(
            httpTitle, httpServer, snmpSysDescr, snmpModel, snmpPrinterName, snmpHrDeviceDescr,
            ssdpManufacturer, ssdpModelName, reverseDnsName, txtModel, txtNote, httpBody
        ).joinToString(" ").lowercase(Locale.US)
        val vendorTokens = PRINTER_MARKERS.filter { identityHaystack.contains(it) }.distinct()
        val nonPrinterTokens = NON_PRINTER_MARKERS
            .filter { containsNonPrinterMarker(identityHaystack, it) }
            .distinct()
        return FingerprintSignals(
            ip = ip,
            observedAtMs = observedAtMs,
            macVendor = macVendor,
            macAddress = macAddress,
            openPorts = openPorts,
            respondingPorts = responding,
            ippAttributesAnswered = strongProtocol && proto.contains("ipp"),
            rawGreetingHasPjl = strongProtocol && proto.contains("raw") &&
                protocolBanner.lowercase(Locale.US).contains("pjl"),
            // 51.6: the model the device reported to a read-only @PJL INFO ID query.
            pjlInfoIdModel = pjlInfoIdModel.trim(),
            lpdAcked = strongProtocol && proto.contains("lpd"),
            httpTitle = httpTitle,
            httpServer = httpServer,
            httpBodyHasPrinterKeywords = HTTP_PRINTER_KEYWORDS.any { bodyText.contains(it) },
            // 51.8: CN and O from the certificate the device presented.
            tlsCommonName = tlsCommonName.trim(),
            tlsOrganization = tlsOrganization.trim(),
            snmpSysDescr = snmpSysDescr,
            // 51.9: hrDeviceDescr is its own signal, not only a fallback for the model.
            snmpHrDeviceDescr = snmpHrDeviceDescr.trim(),
            snmpPrinterName = snmpPrinterName,
            snmpModel = snmpModel,
            mdnsServiceTypes = if (mdnsServiceType.isBlank()) emptyList() else listOf(mdnsServiceType),
            mdnsTxtModel = txtModel,
            mdnsTxtPdl = txtPdl,
            mdnsTxtNote = txtNote,
            reverseDnsName = reverseDnsName,
            ssdpManufacturer = ssdpManufacturer.trim(),
            ssdpModelName = ssdpModelName.trim(),
            ssdpDeviceType = ssdpDeviceType.trim(),
            faviconHash = faviconHash.trim(),
            faviconVendor = faviconVendor.trim(),
            manualModel = manualModel.trim().take(60),
            vendorTokens = vendorTokens,
            nonPrinterTokens = nonPrinterTokens
        )
    }

    /**
     * §51.29/§51.10: the signal set for a candidate that exists only because a print service
     * was announced for it. The announcement is what makes it a sign of life - a host answered
     * the network - and everything else is what this scan actually observed at its address:
     * whether the port it advertised accepted a connection. The service type names the port it
     * advertised and nothing more, so an announced protocol is not a proven one.
     */
    fun signalsFromAnnouncement(
        ip: String,
        observedAtMs: Long,
        serviceType: String,
        txtRecords: List<String>,
        advertisedPort: Int,
        advertisedPortOpen: Boolean
    ): FingerprintSignals = signalsFromProbe(
        ip = ip,
        observedAtMs = observedAtMs,
        openPorts = listOfNotNull(advertisedPort.takeIf { it > 0 && advertisedPortOpen }),
        httpAnswered = false,
        web80 = false,
        web443 = false,
        snmpAnswered = false,
        protocol = "",
        protocolConfidence = 0,
        protocolBanner = "",
        httpTitle = "",
        httpServer = "",
        httpBody = "",
        snmpSysDescr = "",
        snmpModel = "",
        snmpPrinterName = "",
        macAddress = "",
        macVendor = "",
        mdnsServiceType = serviceType,
        mdnsTxtRecords = txtRecords,
        reverseDnsName = ""
    )

    /** §51.14-§51.16 band recorded in a printer profile, or null when none was stored. */
    fun bandOf(diagnosticsJson: String): DeviceBand? = when {
        diagnosticsJson.contains("\"band\":\"CONFIRMED_PRINTER\"") -> DeviceBand.CONFIRMED_PRINTER
        diagnosticsJson.contains("\"band\":\"PRINTER_CANDIDATE\"") -> DeviceBand.PRINTER_CANDIDATE
        diagnosticsJson.contains("\"band\":\"UNKNOWN_DEVICE\"") -> DeviceBand.UNKNOWN_DEVICE
        else -> null
    }


    private fun containsAny(text: String, markers: List<String>): Boolean {
        if (text.isBlank()) return false
        val lower = text.lowercase(Locale.US)
        return markers.any { lower.contains(it) }
    }

    /**
     * §51.17/§51.28: a non-printer marker counts only as a whole word.
     *
     * The markers are short words ("nas", "switch", "dvr", "router"), so a plain substring
     * test reads "Nashville Public Library" as a NAS and "switchboard" as a network switch.
     * That produced a contradiction out of nothing, and a contradiction is what pushes a
     * real printer down to "not a printer" (§51.28). A marker matches when neither
     * neighbour is a letter or a digit, so "NAS", "nas-server" and "Synology NAS DS920+"
     * still match while "nashville", "switchboard" and "gatewayside" do not.
     */
    private fun containsNonPrinterMarker(text: String, marker: String): Boolean {
        if (text.isBlank() || marker.isBlank()) return false
        val haystack = text.lowercase(Locale.US)
        val needle = marker.lowercase(Locale.US)
        var from = 0
        while (from <= haystack.length) {
            val index = haystack.indexOf(needle, from)
            if (index < 0) return false
            val before = if (index == 0) null else haystack[index - 1]
            val afterIndex = index + needle.length
            val after = if (afterIndex >= haystack.length) null else haystack[afterIndex]
            if (!isWordChar(before) && !isWordChar(after)) return true
            from = index + 1
        }
        return false
    }

    private fun isWordChar(character: Char?): Boolean =
        character != null && (character.isLetterOrDigit())

    /**
     * §51.21: the card shows the classification in plain words. Returns the label the
     * user reads, plus the confidence, so no number is shown without its meaning.
     */
    /** 51.24: the band a stored correction names, or null when the text is not one of the three labels. */
    fun correctionBand(kindOverride: String): DeviceBand? =
        DeviceBand.values().firstOrNull { it.arabicLabel == kindOverride.trim() }

    /**
     * 51.24: the user's correction wins the band, raises the score to that band's floor and
     * is listed as its own evidence with the date it was made. Nothing is invented: the
     * other evidence stays exactly as it was collected.
     */
    fun applyUserCorrection(verdict: FingerprintVerdict, correction: UserCorrection): FingerprintVerdict {
        val band = correction.band ?: return verdict
        val floor = when (band) {
            DeviceBand.CONFIRMED_PRINTER -> CONFIRMED_THRESHOLD
            DeviceBand.PRINTER_CANDIDATE -> CANDIDATE_THRESHOLD
            DeviceBand.UNKNOWN_DEVICE -> 0
        }
        val evidence = verdict.evidence + FingerprintEvidence(
            layer = FingerprintLayer.USER_CORRECTION,
            source = "تصحيح المستخدم",
            claim = "المستخدم صنّف هذا الجهاز: ${band.arabicLabel}",
            weight = floor,
            observedAtMs = correction.correctedAtMs
        )
        // The score follows the band the user chose, so the two never disagree: a
        // correction to "unknown" also drops the score below the candidate line.
        val confidence = when (band) {
            DeviceBand.CONFIRMED_PRINTER -> maxOf(verdict.confidence, CONFIRMED_THRESHOLD)
            DeviceBand.PRINTER_CANDIDATE -> maxOf(verdict.confidence, CANDIDATE_THRESHOLD)
                .coerceAtMost(CONFIRMED_THRESHOLD - 1)
            DeviceBand.UNKNOWN_DEVICE -> minOf(verdict.confidence, CANDIDATE_THRESHOLD - 1)
        }
        return verdict.copy(
            confidence = confidence,
            band = band,
            evidence = evidence,
            looksLikeNonPrinter = if (band == DeviceBand.CONFIRMED_PRINTER) false else verdict.looksLikeNonPrinter
        )
    }

    /** 51.24: the card line that carries the correction and its date. */
    fun correctionSummaryLine(correction: UserCorrection): String {
        val band = correction.band ?: return ""
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .format(java.util.Date(correction.correctedAtMs))
        return "${band.arabicLabel} — تصحيح المستخدم بتاريخ $date"
    }

    /**
     * 51.24: the correction a stored row carries, or null when nothing usable was saved.
     * A label outside the three bands, or a missing date, is not a correction - it is
     * ignored rather than turned into an override the user never made.
     */
    fun storedCorrection(kindOverride: String, correctedAtMs: Long): UserCorrection? {
        val correction = UserCorrection(kindOverride, correctedAtMs)
        return if (correction.isValid) correction else null
    }

    /**
     * 51.24 / §51.22: the card line for a corrected row - the band the user chose and the
     * date they chose it, in place of a machine score that would contradict it. Empty when
     * the row carries no usable correction, so the caller keeps its own line.
     */
    fun correctedSummaryLine(kindOverride: String, correctedAtMs: Long): String =
        storedCorrection(kindOverride, correctedAtMs)?.let { correctionSummaryLine(it) }.orEmpty()

    /**
     * §51.21: the band a row is shown with, and the one place its label comes from. A
     * correction the user made by hand outranks the machine verdict (§51.24); with neither
     * there is no band, and the card shows nothing rather than guessing a confidence.
     */
    fun bandForRow(kindOverride: String, correctedAtMs: Long, diagnosticsJson: String): DeviceBand? =
        storedCorrection(kindOverride, correctedAtMs)?.band ?: bandOf(diagnosticsJson)

/**
     * §51.29: the listing decision, taken from observed signs of life only. A non-printer is
     * still listed as a device on the network (§51.28 only forbids showing it as a printer),
     * and an unknown host is listed as unknown with active verification available.
     */
    fun listingFor(verdict: FingerprintVerdict, hasSignOfLife: Boolean): DeviceListing {
        if (!hasSignOfLife && verdict.evidence.isEmpty()) return DeviceListing.HIDDEN
        if (verdict.looksLikeNonPrinter) return DeviceListing.LISTED_UNKNOWN
        return when (verdict.band) {
            DeviceBand.CONFIRMED_PRINTER -> DeviceListing.LISTED_CONFIRMED
            DeviceBand.PRINTER_CANDIDATE -> DeviceListing.LISTED_CANDIDATE
            DeviceBand.UNKNOWN_DEVICE -> DeviceListing.LISTED_UNKNOWN
        }
    }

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

    /**
     * §51.20: the result and duration of every verification attempt (and every refusal) is stored with the
     * evidence, as a "probes" array, so it survives a restart. Nothing is added when no probe ran.
     */
    fun withProbeRecords(json: String, records: List<com.mtolba.printerhubpro.network.ProbeRecord>): String {
        if (records.isEmpty() || !json.endsWith("}") || json.contains("\"probes\":")) return json
        val items = records.joinToString(",") {
            "{\"kind\":\"${escape(it.kind.name)}\",\"attempt\":${it.attempt}," +
                "\"result\":\"${escape(it.result)}\",\"durationMs\":${it.durationMs}}"
        }
        return json.dropLast(1) + ",\"probes\":[$items]}"
    }

    /**
     * §51.3: a fact already recorded in the profile keeps the time it was first read, so the
     * next scan does not present an old observation as a new one, and what is already known is
     * not silently re-dated. Only the read time is carried; every other field comes from the
     * fresh scan, so a claim that changed still changes.
     */
    fun carryForwardJson(previousJson: String, freshJson: String): String {
        if (freshJson.isBlank()) return previousJson
        if (previousJson.isBlank()) return freshJson
        val earlier = evidenceTimes(previousJson)
        if (earlier.isEmpty()) return freshJson
        var merged = freshJson
        EVIDENCE_ITEM.findAll(freshJson).forEach { match ->
            val key = match.groupValues[1] to match.groupValues[4]
            val firstRead = earlier[key] ?: return@forEach
            val freshRead = match.groupValues[6].toLongOrNull() ?: return@forEach
            if (firstRead < freshRead) {
                merged = merged.replaceFirst(
                    match.value,
                    match.value.replace("\"observedAtMs\":$freshRead", "\"observedAtMs\":$firstRead")
                )
            }
        }
        return merged
    }

    /** §51.3: the earliest time each (layer, claim) pair was read, out of a stored verdict. */
    private fun evidenceTimes(json: String): Map<Pair<String, String>, Long> {
        val times = mutableMapOf<Pair<String, String>, Long>()
        EVIDENCE_ITEM.findAll(json).forEach { match ->
            val key = match.groupValues[1] to match.groupValues[4]
            val read = match.groupValues[6].toLongOrNull() ?: return@forEach
            val known = times[key]
            if (known == null || read < known) times[key] = read
        }
        return times
    }

    /**
     * One stored evidence entry, in the exact shape [evidenceJson] writes. Escaped characters
     * are allowed inside the strings, so a claim carrying a quote still parses.
     */
    private val EVIDENCE_ITEM = Regex(
        "\\{\"layer\":\"((?:[^\"\\\\]|\\\\.)*)\",\"specRow\":\"((?:[^\"\\\\]|\\\\.)*)\"," +
            "\"source\":\"((?:[^\"\\\\]|\\\\.)*)\",\"claim\":\"((?:[^\"\\\\]|\\\\.)*)\"," +
            "\"weight\":(-?\\d+),\"observedAtMs\":(\\d+)\\}"
    )

    /**
     * §51.22: one row of the "why did this show up" list - what was claimed, where it came
     * from, how much it weighed, and when it was read.
     */
    data class EvidenceExplanation(
        val claim: String,
        val source: String,
        val weight: Int,
        val readAtMs: Long,
        val readAtText: String
    )

    /** §51.22: the whole answer the button shows. Nothing here was not observed. */
    data class ClassificationExplanation(
        val headline: String,
        val evidence: List<EvidenceExplanation>,
        val contradictions: List<String>
    )

    /**
     * §51.22: the list behind a classification, strongest evidence first. Each row keeps the
     * source it was read from and the time it was read, so the user can check the claim
     * instead of taking the score on trust. Nothing is merged or deduplicated by layer,
     * because two readings from one layer are still two readings.
     */
    fun explainClassification(
        verdict: FingerprintVerdict,
        timeZone: TimeZone = TimeZone.getDefault()
    ): ClassificationExplanation {
        val rows = verdict.evidence
            .sortedWith(compareByDescending<FingerprintEvidence> { it.weight }.thenBy { it.observedAtMs })
            .map { item ->
                EvidenceExplanation(
                    claim = item.claim,
                    source = item.source,
                    weight = item.weight,
                    readAtMs = item.observedAtMs,
                    readAtText = if (item.observedAtMs <= 0L) "" else formatReadAt(item.observedAtMs, timeZone)
                )
            }
        return ClassificationExplanation(
            headline = explainHeadline(verdict),
            evidence = rows,
            contradictions = verdict.contradictions
        )
    }

    /** §51.22: the line above the list, in the spec's own words. */
    fun explainHeadline(verdict: FingerprintVerdict): String {
        val layers = verdict.evidence.map { it.layer }.distinct().size
        return "${bandLabel(verdict)} — ظهر بسبب ${verdict.evidence.size} دليل من $layers طبقة"
    }

    private fun formatReadAt(observedAtMs: Long, timeZone: TimeZone): String {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        format.timeZone = timeZone
        return format.format(Date(observedAtMs))
    }

    /**
     * §51.22: the verdict a printer profile stored with [evidenceJson], read back. Without this
     * the "why did it show up" list had nothing to read: a stored profile carries the evidence as
     * text, and no code turned that text back into evidence. Returns null when the profile holds
     * no stored verdict (no band), so the caller says "no stored evidence" and nothing is invented.
     * An evidence line whose layer this build does not know is skipped, never guessed at.
     */
    fun storedVerdict(diagnosticsJson: String): FingerprintVerdict? {
        val band = bandOf(diagnosticsJson) ?: return null
        val evidence = EVIDENCE_ITEM.findAll(diagnosticsJson).mapNotNull { match ->
            val layer = FingerprintLayer.values().firstOrNull { it.name == match.groupValues[1] }
                ?: return@mapNotNull null
            FingerprintEvidence(
                layer = layer,
                source = unescapeJson(match.groupValues[3]),
                claim = unescapeJson(match.groupValues[4]),
                weight = match.groupValues[5].toIntOrNull() ?: return@mapNotNull null,
                observedAtMs = match.groupValues[6].toLongOrNull() ?: return@mapNotNull null
            )
        }.toList()
        val confidence = STORED_CONFIDENCE.find(diagnosticsJson)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val contradictions = STORED_CONTRADICTIONS.find(diagnosticsJson)?.groupValues?.get(1)?.let { body ->
            STORED_STRING.findAll(body).map { unescapeJson(it.groupValues[1]) }.toList()
        }.orEmpty()
        return FingerprintVerdict(
            confidence = confidence.coerceIn(0, 100),
            band = band,
            evidence = evidence,
            contradictions = contradictions,
            looksLikeNonPrinter = diagnosticsJson.contains("\"label\":\"ليس طابعة\"")
        )
    }

    /**
     * §51.15/§51.23: what one active verification found. [answered] says something replied;
     * [proven] says the reply was a printer protocol (the adaptive probe's own verdict), which is
     * the only thing that may change a classification. An open port that never answered is not proof.
     */
    data class VerificationAnswer(
        val port: Int,
        val answered: Boolean,
        val proven: Boolean,
        val protocol: String = ""
    )

    /**
     * §51.15: the evidence text a profile should store after a verification, with the band
     * re-evaluated from the whole evidence list, never from the probe's own confidence number.
     *
     * - Not proven: the stored text comes back unchanged. A check that answered nothing never
     *   promotes a device, and never demotes it either.
     * - Proven: one protocol line is added with this attempt's source and time. It replaces the
     *   "connection only" port line, because the answer is what that port prior was waiting for;
     *   keeping both would count the same port twice.
     * - Contradictions already stored stay listed and keep their penalty (§51.17). A proven
     *   printer answer is strong printer-side evidence, so it lifts the "not a printer" reading
     *   the way an IPP answer does in [evaluate], but the contradiction is still shown.
     * - The §51.2 single-layer cap applies as in [evaluate].
     * - Earlier read times and recorded probes are carried over (§51.3, §51.20).
     */
    fun applyVerification(storedJson: String, answer: VerificationAnswer, observedAtMs: Long): String {
        if (!answer.proven) return storedJson
        val base = storedVerdict(storedJson)
        val kept = base?.evidence.orEmpty().filterNot {
            it.layer == FingerprintLayer.PROTOCOL && it.claim.startsWith(PORT_ONLY_CLAIM_PREFIX)
        }
        val protocol = answer.protocol.trim().ifBlank { "printer protocol" }
        val line = FingerprintEvidence(
            layer = FingerprintLayer.PROTOCOL,
            source = "Active verification: read-only adaptive probe on port ${answer.port}",
            claim = "Device answered the verification probe as $protocol",
            weight = when (protocol.uppercase(Locale.US)) {
                "IPP", "IPPS" -> 55
                "LPD" -> 25
                else -> 30
            },
            observedAtMs = observedAtMs
        )
        val evidence = kept + line
        val contradictions = base?.contradictions.orEmpty()
        var score = evidence.sumOf { it.weight } - CONTRADICTION_PENALTY * contradictions.size
        if (evidence.map { it.layer }.distinct().size < 2 && score > MAX_SCORE_WITHOUT_CROSS_LAYER) {
            score = MAX_SCORE_WITHOUT_CROSS_LAYER
        }
        score = score.coerceIn(0, 100)
        val band = when {
            score >= CONFIRMED_THRESHOLD -> DeviceBand.CONFIRMED_PRINTER
            score >= CANDIDATE_THRESHOLD -> DeviceBand.PRINTER_CANDIDATE
            else -> DeviceBand.UNKNOWN_DEVICE
        }
        val verdict = FingerprintVerdict(
            confidence = score,
            band = band,
            evidence = evidence,
            contradictions = contradictions,
            looksLikeNonPrinter = false
        )
        var json = evidenceJson(verdict)
        val probesAt = storedJson.lastIndexOf("\"probes\":[")
        if (probesAt >= 0 && storedJson.endsWith("}") && json.endsWith("}")) {
            json = json.dropLast(1) + "," + storedJson.substring(probesAt)
        }
        return carryForwardJson(storedJson, json)
    }

    /**
     * §51.15 + §51.3: what a profile stores when a fresh scan replaces the stored evidence.
     *
     * [carryForwardJson] alone returns the fresh text, so an "Active verification" line written by
     * [applyVerification] was dropped at the next scan and the device read as unproven again.
     * This keeps those lines, with their original source and time, and re-evaluates the band over
     * the combined evidence.
     *
     * - No verification line stored, or no fresh verdict: exactly [carryForwardJson].
     * - A fresh scan that itself got a protocol answer (IPP or LPD) already proves the device, so
     *   the old verification line is not added on top: that would count one protocol twice.
     * - The fresh "connection only" port line is dropped when a verification line is kept, as in
     *   [applyVerification]: the answer is what that port prior was waiting for.
     * - The fresh scan's contradictions and probe records are used; each contradiction still costs
     *   [CONTRADICTION_PENALTY]. The single-layer cap applies.
     *
     * Stopgap: this classification rule moves to Rust with the rest of this file.
     */
    fun mergeScanKeepingVerification(previousJson: String, freshJson: String): String {
        val carried = carryForwardJson(previousJson, freshJson)
        if (freshJson.isBlank() || previousJson.isBlank()) return carried
        val previous = storedVerdict(previousJson) ?: return carried
        val fresh = storedVerdict(freshJson) ?: return carried
        val verified = previous.evidence.filter { it.source.startsWith(VERIFICATION_SOURCE_PREFIX) }
        if (verified.isEmpty()) return carried
        val freshProvedProtocol = fresh.evidence.any {
            it.layer == FingerprintLayer.PROTOCOL && it.source != "" &&
                !it.source.startsWith("TCP connect") && !it.source.startsWith(VERIFICATION_SOURCE_PREFIX)
        }
        if (freshProvedProtocol) return carried
        val evidence = fresh.evidence.filterNot {
            it.layer == FingerprintLayer.PROTOCOL && it.claim.startsWith(PORT_ONLY_CLAIM_PREFIX)
        } + verified
        var score = evidence.sumOf { it.weight } - CONTRADICTION_PENALTY * fresh.contradictions.size
        if (evidence.map { it.layer }.distinct().size < 2 && score > MAX_SCORE_WITHOUT_CROSS_LAYER) {
            score = MAX_SCORE_WITHOUT_CROSS_LAYER
        }
        score = score.coerceIn(0, 100)
        val verdict = FingerprintVerdict(
            confidence = score,
            band = when {
                score >= CONFIRMED_THRESHOLD -> DeviceBand.CONFIRMED_PRINTER
                score >= CANDIDATE_THRESHOLD -> DeviceBand.PRINTER_CANDIDATE
                else -> DeviceBand.UNKNOWN_DEVICE
            },
            evidence = evidence,
            contradictions = fresh.contradictions,
            looksLikeNonPrinter = false
        )
        var json = evidenceJson(verdict)
        val probesAt = freshJson.lastIndexOf("\"probes\":[")
        if (probesAt >= 0 && freshJson.endsWith("}") && json.endsWith("}")) {
            json = json.dropLast(1) + "," + freshJson.substring(probesAt)
        }
        return carryForwardJson(previousJson, json)
    }

    private const val VERIFICATION_SOURCE_PREFIX = "Active verification"

    private const val PORT_ONLY_CLAIM_PREFIX = "Print-range ports accept a connection only"

    private val STORED_CONFIDENCE = Regex("\"confidence\":(\\d+)")
    private val STORED_CONTRADICTIONS = Regex("\"contradictions\":\\[((?:\"(?:[^\"\\\\]|\\\\.)*\",?)*)\\]")
    private val STORED_STRING = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")

    private fun unescapeJson(value: String): String =
        Regex("\\\\(.)").replace(value) { it.groupValues[1] }

    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
        .replace("\r", " ")
}
