package com.mtolba.printerhubpro.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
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

    /**
     * 51.12: the default hostname each vendor ships its printers with. A device that has not
     * answered anything can still name its maker in its own hostname, which is a real signal
     * and not a guess - every pattern below is one the vendor itself assigns.
     */

    /** 51.12: the vendor a hostname names, or "" when it names none. */
    fun vendorFromHostname(hostname: String): String {
        return com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintVendorFromHostname(hostname)
    }

    /**
     * §51.2/§51.13: evaluate every signal the caller observed and return the score,
     * the band, the evidence list and any contradiction.
     */
    fun evaluate(signals: FingerprintSignals): FingerprintVerdict {
        return verdictFromJson(
            com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintEvaluate(signalsToJson(signals)),
            "evaluate"
        )
    }

    /** Ports the LAN probe asks the adaptive probe about (§51.5 non-standard print ports). */
    val PROTOCOL_PROBE_PORTS: List<Int> = listOf(
        631, 9100, 9101, 9102, 9103, 9104, 9105, 9106, 9107, 515, 1515, 2515, 20515
    )

    /**
     * 51.10: the spec lists model, notes and supported protocols as the TXT fields worth
     * reading. "pdl" is the languages the device says it speaks; "note"/"notes" is free
     * text a person typed at the printer, so it is identity text (it can name the vendor or
     * a non-printer) and never evidence by itself.
     */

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
        manualModel: String = "",
        /**
         * Doc 12 step 3: true when the request was built from a stored row rather than from a live
         * probe. The engine then reads none of the open scan's answers: a stored verdict is built
         * from what the row stored, or the same row would derive a stronger verdict during a sweep
         * than outside one.
         */
        fromStored: Boolean = false,
        /**
         * Doc 12 step 3: the one call that reaches the engine. Injectable so a JVM test can read the
         * request a caller builds - a stored row's request in particular - without the native
         * runtime, which is the only way to prove that a stored row still says it is one.
         */
        send: (String) -> String = { signalsFromProbeBridge(it) }
    ): FingerprintSignals {
        // The protocol word and its confidence are not part of the request: a word at a
        // threshold is what let an open port stand in for an answer. The engine reads the
        // answer this scan's probe actually decoded, keyed by host and port.
        val request = JSONObject().apply {
            put("ip", ip)
            put("observedAtMs", observedAtMs)
            put("openPorts", JSONArray(openPorts))
            put("httpAnswered", httpAnswered)
            put("web80", web80)
            put("web443", web443)
            put("snmpAnswered", snmpAnswered)
            put("serviceBanner", protocolBanner)
            put("pjlInfoIdModel", pjlInfoIdModel)
            put("httpTitle", httpTitle)
            put("httpServer", httpServer)
            put("httpBody", httpBody)
            put("snmpSysDescr", snmpSysDescr)
            put("snmpModel", snmpModel)
            put("snmpPrinterName", snmpPrinterName)
            put("snmpHrDeviceDescr", snmpHrDeviceDescr)
            put("macAddress", macAddress)
            put("macVendor", macVendor)
            put("mdnsServiceType", mdnsServiceType)
            put("mdnsTxtRecords", JSONArray(mdnsTxtRecords))
            put("reverseDnsName", reverseDnsName)
            put("tlsCommonName", tlsCommonName)
            put("tlsOrganization", tlsOrganization)
            put("ssdpManufacturer", ssdpManufacturer)
            put("ssdpModelName", ssdpModelName)
            put("ssdpDeviceType", ssdpDeviceType)
            put("faviconHash", faviconHash)
            put("faviconVendor", faviconVendor)
            put("manualModel", manualModel)
            put("fromStored", fromStored)
        }.toString()
        return signalsFromJson(send(request))
    }

    /** Doc 12 step 3: the §51 signal set for one probe request, as the engine returns it. */
    internal fun signalsFromProbeBridge(requestJson: String): String =
        com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintSignalsFromProbe(requestJson)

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
    ): FingerprintSignals =
        signalsFromJson(
            com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintSignalsFromAnnouncement(
                JSONObject().apply {
                    put("ip", ip)
                    put("observedAtMs", observedAtMs)
                    put("serviceType", serviceType)
                    put("txtRecords", JSONArray(txtRecords))
                    put("advertisedPort", advertisedPort)
                    put("advertisedPortOpen", advertisedPortOpen)
                }.toString()
            )
        )

    /** §51.14-§51.16 band recorded in a printer profile, or null when none was stored. */
    fun bandOf(diagnosticsJson: String): DeviceBand? =
        com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintBandOf(diagnosticsJson)
            .let { name -> DeviceBand.values().firstOrNull { it.name == name } }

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

    /**
     * §51.21: the card shows the classification in plain words. Returns the label the
     * user reads, plus the confidence, so no number is shown without its meaning.
     */
    /** 51.24: the band a stored correction names, or null when the text is not one of the three labels. */
    fun correctionBand(kindOverride: String): DeviceBand? =
        com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintCorrectionBand(kindOverride)
            .let { name -> DeviceBand.values().firstOrNull { it.name == name } }

    /**
     * 51.24: the user's correction wins the band, raises the score to that band's floor and
     * is listed as its own evidence with the date it was made. Nothing is invented: the
     * other evidence stays exactly as it was collected.
     */
    fun applyUserCorrection(verdict: FingerprintVerdict, correction: UserCorrection): FingerprintVerdict {
        return verdictFromJson(
            com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintApplyUserCorrection(
                verdictToJson(verdict),
                correction.kindLabel,
                correction.correctedAtMs
            ),
            "applyUserCorrection"
        )
    }

    /** 51.24: the card line that carries the correction and its date. */
    fun correctionSummaryLine(correction: UserCorrection): String {
        val band = correction.band ?: return ""
        return com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintCorrectionSummaryLine(
            band.arabicLabel,
            correction.correctedAtMs,
            correctionDateText(correction.correctedAtMs)
        )
    }

    /**
     * 51.24: the correction a stored row carries, or null when nothing usable was saved.
     * A label outside the three bands, or a missing date, is not a correction - it is
     * ignored rather than turned into an override the user never made.
     */
    fun storedCorrection(kindOverride: String, correctedAtMs: Long): UserCorrection? {
        return correctionFromEngine(kindOverride, correctedAtMs)
    }

    /**
     * 51.24 / §51.22: the card line for a corrected row - the band the user chose and the
     * date they chose it, in place of a machine score that would contradict it. Empty when
     * the row carries no usable correction, so the caller keeps its own line.
     */
    fun correctedSummaryLine(kindOverride: String, correctedAtMs: Long): String =
        com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintCorrectedSummaryLine(
            kindOverride,
            correctedAtMs,
            correctionDateText(correctedAtMs)
        )

    /**
     * §51.21: the band a row is shown with, and the one place its label comes from. A
     * correction the user made by hand outranks the machine verdict (§51.24); with neither
     * there is no band, and the card shows nothing rather than guessing a confidence.
     */
    fun bandForRow(kindOverride: String, correctedAtMs: Long, diagnosticsJson: String): DeviceBand? =
        com.mtolba.printerhubpro.nativecore.RustNetBridge
            .fingerprintBandForRow(kindOverride, correctedAtMs, diagnosticsJson)
            .let { name -> DeviceBand.values().firstOrNull { it.name == name } }

/**
     * §51.29: the listing decision, taken from observed signs of life only. A non-printer is
     * still listed as a device on the network (§51.28 only forbids showing it as a printer),
     * and an unknown host is listed as unknown with active verification available.
     */
    fun listingFor(verdict: FingerprintVerdict, hasSignOfLife: Boolean): DeviceListing {
        val name = com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintListingFor(
            verdictToJson(verdict),
            hasSignOfLife
        )
        return DeviceListing.values().firstOrNull { it.name == name }
            ?: throw com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable(
                "classification did not run: the engine answered no listing"
            )
    }

    fun bandLabel(verdict: FingerprintVerdict): String {
        return com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintBandLabel(verdictToJson(verdict))
    }

    /** §51.21: one short line for the device card. */
    fun summaryLine(verdict: FingerprintVerdict): String {
        return com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintSummaryLine(verdictToJson(verdict))
    }

    /**
     * §51.3/§51.22: the evidence is stored in the printer profile with its source and
     * time, so it can be shown on request and never re-collected blindly.
     */
    fun evidenceJson(verdict: FingerprintVerdict): String {
        return com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintEvidenceJson(verdictToJson(verdict))
    }

    /**
     * §51.20: the result and duration of every verification attempt (and every refusal) is stored with the
     * evidence, as a "probes" array, so it survives a restart. Nothing is added when no probe ran.
     */
    fun withProbeRecords(json: String, records: List<com.mtolba.printerhubpro.network.ProbeRecord>): String {
        val recordsJson = JSONArray().apply {
            records.forEach { record ->
                put(JSONObject().apply {
                    put("kind", record.kind.name)
                    put("attempt", record.attempt)
                    put("result", record.result)
                    put("durationMs", record.durationMs)
                })
            }
        }.toString()
        return com.mtolba.printerhubpro.nativecore.RustNetBridge
            .fingerprintWithProbeRecords(json, recordsJson)
    }

    /**
     * §51.3: a fact already recorded in the profile keeps the time it was first read, so the
     * next scan does not present an old observation as a new one, and what is already known is
     * not silently re-dated. Only the read time is carried; every other field comes from the
     * fresh scan, so a claim that changed still changes.
     */
    fun carryForwardJson(previousJson: String, freshJson: String): String {
        return com.mtolba.printerhubpro.nativecore.RustNetBridge
            .fingerprintCarryForwardJson(previousJson, freshJson)
    }

    /** §51.3: the earliest time each (layer, claim) pair was read, out of a stored verdict. */

    /**
     * One stored evidence entry, in the exact shape [evidenceJson] writes. Escaped characters
     * are allowed inside the strings, so a claim carrying a quote still parses.
     */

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
        val answer = JSONObject(
            com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintExplainClassification(
                verdictToJson(verdict)
            )
        )
        val rows = ArrayList<EvidenceExplanation>()
        val items = answer.optJSONArray("rows")
        if (items != null) {
            for (index in 0 until items.length()) {
                val row = items.optJSONObject(index) ?: continue
                val readAtMs = row.optLong("readAtMs")
                rows.add(
                    EvidenceExplanation(
                        claim = row.optString("claim"),
                        source = row.optString("source"),
                        weight = row.optInt("weight"),
                        readAtMs = readAtMs,
                        readAtText = if (readAtMs <= 0L) "" else formatReadAt(readAtMs, timeZone)
                    )
                )
            }
        }
        val contradictions = ArrayList<String>()
        val conflicts = answer.optJSONArray("contradictions")
        if (conflicts != null) {
            for (index in 0 until conflicts.length()) contradictions.add(conflicts.optString(index))
        }
        return ClassificationExplanation(
            headline = answer.optString("headline"),
            evidence = rows,
            contradictions = contradictions
        )
    }

    /** §51.22: the line above the list, in the spec's own words. */
    fun explainHeadline(verdict: FingerprintVerdict): String {
        return com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintExplainClassification(
            verdictToJson(verdict)
        ).let { json -> JSONObject(json).optString("headline") }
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
        val answer = com.mtolba.printerhubpro.nativecore.RustNetBridge.fingerprintStoredVerdict(diagnosticsJson)
        if (answer.isEmpty() || answer == "null") return null
        return verdictFromJson(answer, "storedVerdict")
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
        val answerJson = JSONObject().apply {
            put("port", answer.port)
            put("answered", answer.answered)
            put("proven", answer.proven)
            put("protocol", answer.protocol)
        }.toString()
        return com.mtolba.printerhubpro.nativecore.RustNetBridge
            .fingerprintApplyVerification(storedJson, answerJson, observedAtMs)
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
        return com.mtolba.printerhubpro.nativecore.RustNetBridge
            .fingerprintMergeScanKeepingVerification(previousJson, freshJson)
    }

    // ------------------------------------------------------------------
    // Spec §51: the bridge. Every rule below is the engine's; these
    // functions hand over what was observed and read back what it decided.
    // ------------------------------------------------------------------

    private fun signalsToJson(signals: FingerprintSignals): String = JSONObject().apply {
        put("ip", signals.ip)
        put("observedAtMs", signals.observedAtMs)
        put("macVendor", signals.macVendor)
        put("macAddress", signals.macAddress)
        put("openPorts", JSONArray(signals.openPorts))
        put("respondingPorts", JSONArray(signals.respondingPorts))
        put("ippAttributesAnswered", signals.ippAttributesAnswered)
        put("rawGreetingHasPjl", signals.rawGreetingHasPjl)
        put("lpdAcked", signals.lpdAcked)
        put("pjlInfoIdModel", signals.pjlInfoIdModel)
        put("httpTitle", signals.httpTitle)
        put("httpServer", signals.httpServer)
        put("httpBodyHasPrinterKeywords", signals.httpBodyHasPrinterKeywords)
        put("faviconHash", signals.faviconHash)
        put("faviconVendor", signals.faviconVendor)
        put("manualModel", signals.manualModel)
        put("tlsCommonName", signals.tlsCommonName)
        put("tlsOrganization", signals.tlsOrganization)
        put("snmpSysDescr", signals.snmpSysDescr)
        put("snmpHrDeviceDescr", signals.snmpHrDeviceDescr)
        put("snmpPrinterName", signals.snmpPrinterName)
        put("snmpModel", signals.snmpModel)
        put("mdnsServiceTypes", JSONArray(signals.mdnsServiceTypes))
        put("mdnsTxtModel", signals.mdnsTxtModel)
        put("mdnsTxtPdl", JSONArray(signals.mdnsTxtPdl))
        put("mdnsTxtNote", signals.mdnsTxtNote)
        put("ssdpManufacturer", signals.ssdpManufacturer)
        put("ssdpModelName", signals.ssdpModelName)
        put("ssdpDeviceType", signals.ssdpDeviceType)
        put("reverseDnsName", signals.reverseDnsName)
        put("vendorTokens", JSONArray(signals.vendorTokens))
        put("nonPrinterTokens", JSONArray(signals.nonPrinterTokens))
    }.toString()

    private fun signalsFromJson(json: String): FingerprintSignals {
        val root = JSONObject(json)
        return FingerprintSignals(
            ip = root.optString("ip"),
            observedAtMs = root.optLong("observedAtMs"),
            macVendor = root.optString("macVendor"),
            macAddress = root.optString("macAddress"),
            openPorts = ints(root, "openPorts"),
            respondingPorts = ints(root, "respondingPorts"),
            ippAttributesAnswered = root.optBoolean("ippAttributesAnswered"),
            rawGreetingHasPjl = root.optBoolean("rawGreetingHasPjl"),
            lpdAcked = root.optBoolean("lpdAcked"),
            pjlInfoIdModel = root.optString("pjlInfoIdModel"),
            httpTitle = root.optString("httpTitle"),
            httpServer = root.optString("httpServer"),
            httpBodyHasPrinterKeywords = root.optBoolean("httpBodyHasPrinterKeywords"),
            faviconHash = root.optString("faviconHash"),
            faviconVendor = root.optString("faviconVendor"),
            manualModel = root.optString("manualModel"),
            tlsCommonName = root.optString("tlsCommonName"),
            tlsOrganization = root.optString("tlsOrganization"),
            snmpSysDescr = root.optString("snmpSysDescr"),
            snmpHrDeviceDescr = root.optString("snmpHrDeviceDescr"),
            snmpPrinterName = root.optString("snmpPrinterName"),
            snmpModel = root.optString("snmpModel"),
            mdnsServiceTypes = strings(root, "mdnsServiceTypes"),
            mdnsTxtModel = root.optString("mdnsTxtModel"),
            mdnsTxtPdl = strings(root, "mdnsTxtPdl"),
            mdnsTxtNote = root.optString("mdnsTxtNote"),
            ssdpManufacturer = root.optString("ssdpManufacturer"),
            ssdpModelName = root.optString("ssdpModelName"),
            ssdpDeviceType = root.optString("ssdpDeviceType"),
            reverseDnsName = root.optString("reverseDnsName"),
            vendorTokens = strings(root, "vendorTokens"),
            nonPrinterTokens = strings(root, "nonPrinterTokens")
        )
    }

    private fun verdictToJson(verdict: FingerprintVerdict): String = JSONObject().apply {
        put("confidence", verdict.confidence)
        put("band", verdict.band.name)
        put("looksLikeNonPrinter", verdict.looksLikeNonPrinter)
        put("evidence", JSONArray().apply {
            verdict.evidence.forEach { item ->
                put(JSONObject().apply {
                    put("layer", item.layer.name)
                    put("source", item.source)
                    put("claim", item.claim)
                    put("weight", item.weight)
                    put("observedAtMs", item.observedAtMs)
                })
            }
        })
        put("contradictions", JSONArray(verdict.contradictions))
    }.toString()

    private fun verdictFromJson(json: String, what: String): FingerprintVerdict {
        val root = JSONObject(json)
        val band = DeviceBand.values().firstOrNull { it.name == root.optString("band") }
            ?: throw com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable(
                "classification did not run: the engine answered no band for $what"
            )
        val evidence = ArrayList<FingerprintEvidence>()
        val items = root.optJSONArray("evidence")
        if (items != null) {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val layer = FingerprintLayer.values().firstOrNull { it.name == item.optString("layer") }
                    ?: continue
                evidence.add(
                    FingerprintEvidence(
                        layer = layer,
                        source = item.optString("source"),
                        claim = item.optString("claim"),
                        weight = item.optInt("weight"),
                        observedAtMs = item.optLong("observedAtMs")
                    )
                )
            }
        }
        return FingerprintVerdict(
            confidence = root.optInt("confidence"),
            band = band,
            evidence = evidence,
            contradictions = strings(root, "contradictions"),
            looksLikeNonPrinter = root.optBoolean("looksLikeNonPrinter")
        )
    }

    private fun ints(root: JSONObject, key: String): List<Int> {
        val array = root.optJSONArray(key) ?: return emptyList()
        val out = ArrayList<Int>(array.length())
        for (index in 0 until array.length()) out.add(array.optInt(index))
        return out
    }

    private fun strings(root: JSONObject, key: String): List<String> {
        val array = root.optJSONArray(key) ?: return emptyList()
        val out = ArrayList<String>(array.length())
        for (index in 0 until array.length()) out.add(array.optString(index))
        return out
    }

    /** 51.24: the correction a stored row carries, as the engine reports it. */
    private fun correctionFromEngine(kindLabel: String, correctedAtMs: Long): UserCorrection? {
        val answer = com.mtolba.printerhubpro.nativecore.RustNetBridge
            .fingerprintStoredCorrection(kindLabel, correctedAtMs)
        if (answer.isEmpty()) return null
        val bandName = answer.substringBefore('|')
        val band = DeviceBand.values().firstOrNull { it.name == bandName } ?: return null
        val at = answer.substringAfter('|', "0").toLongOrNull() ?: return null
        return UserCorrection(band.arabicLabel, at)
    }

    /** 51.24: the date the correction line shows, in the phone's own time zone. */
    private fun correctionDateText(correctedAtMs: Long): String =
        if (correctedAtMs <= 0L) "" else SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .format(Date(correctedAtMs))

}
