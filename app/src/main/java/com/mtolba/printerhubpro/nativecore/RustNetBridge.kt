package com.mtolba.printerhubpro.nativecore

import android.util.Log
import com.mtolba.printerhubpro.network.SnmpV3Credentials
import com.mtolba.printerhubpro.network.SnmpV3Result
import org.json.JSONArray
import org.json.JSONObject

object RustNetBridge {
    /** One tag for the sweep decision line, so `adb logcat -s TolbaSweep` answers the subnet question. */
    private const val SWEEP_TAG = "TolbaSweep"

    private const val tag = "RustNetBridge"

    enum class Backend {
        /** The one identity implementation. There is no second one to fall back to. */
        RUST
    }

    data class IdentityAnalysis(
        val normalizedIdentity: String,
        val vendor: String,
        val modelFamily: String,
        val confidenceScore: Int,
        val deviceClass: String = "Unknown",
        val isLegacy: Boolean = false,
        val isVirtual: Boolean = false,
        val aliasHits: List<String> = emptyList(),
        val reasons: List<String> = emptyList(),
        val backend: Backend,
        val error: String? = null,
        /** E23: what Rust established about the device. Null when Rust sent no object: unknown, never an empty identity. */
        val deviceIdentity: DeviceIdentity? = null,
        /** E23: names of identity fields Rust could not establish. Null when the key was absent. */
        val unknownIdentityFields: List<String>? = null,
        /** E23: "deviceId" | "nameOnly" | "unknown". Absent or any other value is "unknown". */
        val modelBasis: String = "unknown"
    )

    /** E23 deviceIdentity: every field null when Rust did not establish it. [color] and [multifunction] are Boolean?. */
    data class DeviceIdentity(
        val manufacturer: String? = null,
        val model: String? = null,
        val serialNumber: String? = null,
        val firmwareVersion: String? = null,
        val deviceDescription: String? = null,
        val deviceType: String? = null,
        val printerTechnology: String? = null,
        val color: Boolean? = null,
        val multifunction: Boolean? = null,
        val macAddress: String? = null,
        val ipAddress: String? = null,
        val hostname: String? = null,
        val connectionType: String? = null,
        /**
         * 46.2: the IEEE 1284 device id exactly as the printer reported it, or null when no source read
         * one. It is not one of the thirteen identity fields: it is the string the bundled catalog's
         * device-id key is matched against.
         */
        val reportedDeviceId: String? = null
    )

    /**
     * E23: network facts for one device. Every field is null when Rust did not report it, never 0 or empty.
     * [lastSeen] and [lastSuccessfulCommunication] are RFC 3339 strings.
     */
    data class NetworkInfo(
        val supportedProtocols: List<String>?,
        val openPorts: List<Int>?,
        val responseTimeMs: Long?,
        val lastSeen: String?,
        val lastSuccessfulCommunication: String?,
        val signalDbm: Int?
    )

    /** E23 input facts for [networkInfo]; null fields are left out of the JSON, never sent as 0. Times are epoch millis. */
    data class NetworkFacts(
        val supportedProtocols: List<String>? = null,
        val openPorts: List<Int>? = null,
        val responseTimeMs: Long? = null,
        val lastSeenMs: Long? = null,
        val lastSuccessfulCommunicationMs: Long? = null,
        val signalDbm: Int? = null
    )

    data class IppEndpoint(
        val host: String,
        val port: Int,
        val path: String,
        val serviceType: String,
        val protocolHint: String,
        val allowSelfSignedTls: Boolean = false
    )

    data class IppAttribute(
        val group: String,
        val name: String,
        val value: String,
        val valueTag: String
    )

    /** One job the printer is holding, as Get-Jobs reported it. */
    data class HeldJob(
        val jobId: Int,
        val jobName: String,
        val jobState: String,
        val jobStateReasons: List<String>,
        val jobHoldUntil: String,
        val user: String,
        val sizeKOctets: Int
    )

    /**
     * Spec 43.3. [jobs] is empty when the printer holds nothing, and [ok] is false with [reason] or
     * [error] set when the query itself failed: an empty list is never used to mean "failed".
     */
    data class HeldJobsResult(
        val ok: Boolean,
        val operation: String,
        val classification: String,
        val reason: String,
        val error: String,
        val endpointUrl: String,
        val printerUri: String,
        val ippStatusCode: Int,
        val ippStatusText: String,
        val outcome: String,
        val jobs: List<HeldJob>
    )

    /**
     * Spec 43.3. Read from what the printer announced, never guessed: [malformed] is true when the
     * attributes could not be read at all, which the screen must show as "unknown", not as "no".
     */
    data class PullPrintSupport(
        val pullPrintSupported: Boolean,
        val pinReleaseSupported: Boolean,
        val malformed: Boolean = false
    )

    data class IppJobOptions(
        val media: String = "",
        val mediaSource: String = "",
        val sides: String = "",
        val printColorMode: String = "",
        val printQuality: Int = -1,
        val printScaling: String = "",
        val pageRange: String = "",
        /**
         * 34.26: the four media-col margin members, in hundredths of a millimetre, and the chosen
         * paper's own millimetres. IPP does not allow `media` and `media-col` on one request, so a job
         * with a margin carries its paper inside the collection as media-size; all four are null or all
         * four are set, which printing/IppMarginFields decides.
         */
        val marginTop: Int? = null,
        val marginBottom: Int? = null,
        val marginLeft: Int? = null,
        val marginRight: Int? = null,
        /** The chosen paper's size in MILLIMETRES (210, not 21000): the engine multiplies by 100 itself. */
        val mediaWidthMm: Int? = null,
        val mediaHeightMm: Int? = null,
        /** "landscape" | "portrait"; empty/AUTO = omitted (printer default). RFC 8011 enum 3/4. */
        val orientation: String = "",
        /** PWG 5100.13 media-type keyword (e.g. "stationery"); empty = omitted. */
        val mediaType: String = "",
        /** Spec 43 secure print PIN. SECRET: memory only, never logged (toString redacts it). */
        val jobPassword: String = "",
        /** Spec 43 `job-hold-until` keyword, e.g. "indefinite"; empty = print now. */
        val jobHoldUntil: String = "",
        /**
         * Spec 43: the app recorded that this job must wait for a PIN at the printer. True with an
         * empty [jobPassword] is a contradiction and the engine refuses it rather than printing the
         * job openly; false means secure print was never asked for.
         */
        val securePrintRequested: Boolean = false,
        /** Content-derived key of one user submission. Empty = the job is not keyed (today's behaviour). */
        val idempotencyKey: String = "",
        /** True only for a send the user confirmed after an uncertain-outcome refusal. */
        val resendUncertain: Boolean = false,
        /** Spec 22.1: the user allowed this printer to receive a document over plain ipp://. Default false. */
        val allowPlaintextDocument: Boolean = false,
        /**
         * 34.26.b: PWG 5100.1 `page-delivery` keyword for this job ("standard", "reverse-order",
         * "same-order-reverse"); empty = the app said nothing and no attribute is sent.
         */
        val pageDelivery: String = "",
        /**
         * 34.26.b: the keywords the printer advertised in `page-delivery-supported`, as its own
         * Get-Printer-Attributes answer named them. The engine refuses to encode a keyword this list does not
         * contain, so an empty list here is the printer having advertised nothing - not a permission slip.
         */
        val pageDeliverySupported: List<String> = emptyList(),
        /**
         * Spec 43.2/43.6: IPP `job-account-id`. What the user entered for this job, or the default saved
         * for this printer when the job named none (printing/AccountingPrefill); "" = omitted. Treated
         * like the PIN: never logged, toString redacts it.
         */
        val jobAccountId: String = "",
        /** Spec 43.2: IPP `job-accounting-user-id`. Same rules as [jobAccountId]. */
        val jobAccountingUserId: String = "",
        /**
         * Spec 34.26: the margin this job asks for, in whole millimetres, already clamped to what
         * the printer advertised by MarginPolicy. null means the user specified nothing, so no
         * media-col margin goes out and the printer default applies. 0 is a real request and is
         * sent as one - absent and zero are different facts.
         */

        /** Spec 6.19: pages per side, or null for none. Null and 1 send no number-up attribute. */
        val pagesPerSheet: Int? = null,
        /**
         * 6.27: collation, as the RFC 8011 5.2.4 multiple-document-handling keyword the engine maps -
         * "collated" or "uncollated". Empty sends no attribute at all, which is what a single copy and
         * a printer that never reported the capability both get. The engine drops a word it cannot map
         * and says so in collate_note; it never guesses one.
         */
        val collate: String = "",
        /**
         * 6.27 / 34.11: the finishing names this job asks for, in the engine's own vocabulary
         * ("staple", "punch", "bind", "saddle-stitch", "edge-stitch", "fold", "trim", "booklet").
         *
         * The engine maps each name to its RFC 8011 `finishings` enum and sends the attribute, and a
         * name it cannot map is dropped and reported in `finishingsNote` rather than guessed at.
         * Empty sends no attribute at all: a job that asked for no finishing is not a job that asked
         * for "none", and IPP says so with a different enum.
         */
        val finishings: List<String> = emptyList()
    ) {
        override fun toString(): String =
            "IppJobOptions(media=$media, mediaSource=$mediaSource, sides=$sides, " +
                "printColorMode=$printColorMode, printQuality=$printQuality, printScaling=$printScaling, " +
                "pageRange=$pageRange, orientation=$orientation, " +
                "mediaType=$mediaType, jobPassword=${if (jobPassword.isEmpty()) "" else "<redacted>"}, " +
                "jobHoldUntil=$jobHoldUntil, securePrintRequested=$securePrintRequested, " +
                "jobAccountId=${if (jobAccountId.isEmpty()) "" else "<redacted>"}, " +
                "jobAccountingUserId=${if (jobAccountingUserId.isEmpty()) "" else "<redacted>"}, " +
                "margin=${marginTop ?: "none"}/${marginBottom ?: "none"}/${marginLeft ?: "none"}/${marginRight ?: "none"}, " +
                "finishings=$finishings, " +
                "idempotencyKey=$idempotencyKey, resendUncertain=$resendUncertain)"
    }

    data class IppOperationResult(
        val ok: Boolean,
        val operation: String,
        val traceRequestId: String,
        val classification: String,
        val reason: String,
        val scheme: String,
        val host: String,
        val port: Int,
        val path: String,
        val endpointUrl: String,
        val printerUri: String,
        val serviceType: String,
        val protocolHint: String,
        val httpStatus: Int,
        val ippStatusCode: Int,
        val ippStatusText: String,
        val requestId: Int,
        val tcpReachable: Boolean,
        val httpPostCount: Int,
        val requestHasCopies: Boolean,
        val requestHasMediaSource: Boolean,
        val requestHasSides: Boolean,
        val requestHasPrintColorMode: Boolean,
        val requestHasPrintQuality: Boolean,
        val requestHasPrintScaling: Boolean,
        val requestHasPageRanges: Boolean,
        val requestHasOrientationRequested: Boolean = false,
        val requestHasMediaType: Boolean = false,
        /** Non-empty when a caller-supplied orientation token was rejected and the attribute omitted. */
        val orientationRequestedNote: String = "",
        val requestedCopies: Int,
        val copiesSupportedReported: Boolean,
        val copiesSupportedValues: String,
        val attributes: List<IppAttribute>,
        val jobId: Int,
        val jobState: Int = -1,
        /** "failed" = definitive; "uncertain" = request reached the wire, outcome unknown — never auto-retry. */
        val outcome: String = "failed",
        val error: String,
        /** Spec 22.1: true only when this exchange ran inside TLS. */
        val transportEncrypted: Boolean = false,
        /** Non-empty only when the document went out unencrypted by the user's choice. */
        val transportNote: String = "",
        /** Rust cut the attribute list short (E19). True means `attributes` is not the full answer; absent = false. */
        val attributesTruncated: Boolean = false,
        /** Spec 31.2 / 34: media-col-ready entries. mediaWeightGsm is null when the printer did not report it (Unknown). */
        val mediaColReady: List<MediaColReadyEntry> = emptyList(),
        /**
         * Spec 31.3: the media the printer says is loaded right now (IPP media-ready), in the order it
         * sent them. Empty = it did not report the attribute, which is not "nothing is loaded".
         */
        val mediaReady: List<String> = emptyList(),
        /**
         * Spec 43.5: names (never values) of attributes the printer reported as ignored or substituted
         * (e.g. "job-account-id"). Empty = none reported.
         */
        val ignoredAttributes: List<String> = emptyList()
    ) {
        /** True when the printer ignored the account field, so the job must not be claimed as accounted. */
        val accountingIgnored: Boolean
            get() = ignoredAttributes.any { it == "job-account-id" || it == "job-accounting-user-id" }
    }

    data class MediaColReadyEntry(val mediaSource: String, val mediaWeightGsm: Int?)

    data class TcpProbeResult(
        val ok: Boolean,
        val host: String,
        val port: Int,
        val timeoutMs: Int,
        /**
         * 51.49: three answers, not two. True the host answered, false it did not, null the probe
         * never ran (the engine was told to leave by something that is not an IP address, or its
         * reply could not be read). A Boolean here forced "I could not ask" to be reported as
         * "not reachable", which the callers turned into "closed".
         */
        val reachable: Boolean?,
        val portOpen: Boolean,
        val latencyMs: Int,
        val reason: String,
        val error: String,
        /**
         * 51.2a: what the connect said, in the engine's five names - "open", "refused", "timedOut",
         * "unreachable", "couldNotSend". Empty when the reply does not carry it, which is unknown
         * and never a refusal: a caller that needs to tell a refusal from a timeout reads this, and
         * a caller that does not is unaffected.
         */
        val state: String = ""
    )

    /**
     * Three answers, not two: true the name resolves, false it does not, null the lookup itself could
     * not be made. The connection test shows those differently, so a Boolean would lose a case.
     */
    data class HostResolutionResult(
        val host: String,
        val resolved: Boolean?,
        val addresses: List<String>,
        val reason: String
    )

    /**
     * One printer mDNS found, in the engine's own terms. [txt] keeps the printer's strings in the
     * order it wrote them, because two records with the same key are not a map.
     *
     * This is the record the listener heard, before the plan merges anything. The merged view the
     * mDNS plan builds is a different type, [MdnsService], and the two are kept apart on purpose:
     * one is what arrived on 5353, the other is what the engine concluded from all of it.
     */
    data class MdnsServiceRecord(
        val serviceName: String,
        val serviceType: String,
        val hostAddress: String,
        val port: Int,
        val txt: List<Pair<String, String>>,
        /**
         * The interface the answer arrived on, as the listener named it. Required, not defaulted:
         * the engine names the interface for every record it hears, so a caller that leaves this
         * out would be passing an empty string that reads on screen as a real answer.
         */
        val interfaceAddress: String
    )

    /**
     * What a discovery run came back with. [listened] is the field that matters: false means the
     * engine never had a socket on 5353, so an empty [services] is not "no printers found" and must
     * never be shown as one. [reason] says why it could not listen.
     */
    data class MdnsDiscoveryResult(
        val listened: Boolean,
        val ok: Boolean,
        val reason: String,
        val services: List<MdnsServiceRecord>
    )

    /**
     * One consumable the printer reported about itself over IPP. [kind] is the printer's own word,
     * mapped to INK / TONER / DRUM / FUSER / WASTE_TONER / MAINTENANCE_KIT / OTHER by the engine, and
     * [levelPercent] is null when the device reported no usable level - never 0.
     */
    data class MarkerSupply(
        val channel: String,
        val kind: String,
        val levelPercent: Int?,
        val source: String,
        val name: String?
    )

    /** The canonical name of a host, or [name] blank when there is none to report. */
    data class ReverseDnsResult(
        val host: String,
        val name: String,
        val ok: Boolean,
        val reason: String
    )

    /**
     * Whether a host answered, and how it was asked: [method] is "icmp", "tcp-echo" or "none", and
     * [icmp] says what the ICMP attempt did. An app may not open a raw socket, so the usual answer is
     * the TCP echo fallback - and the result says so instead of implying a ping was answered.
     */
    data class ReachabilityResult(
        val host: String,
        val timeoutMs: Int,
        val reachable: Boolean?,
        val method: String,
        val icmp: String,
        val latencyMs: Int,
        val reason: String
    )

    data class TcpSendResult(
        val ok: Boolean,
        val host: String,
        val port: Int,
        val timeoutMs: Int,
        val bytesSent: Int,
        /** "failed" | "uncertain" - uncertain = the write had started when it stopped. */
        val outcome: String = "failed",
        val reason: String,
        val error: String
    )

    /** Adaptive behavioral classification of a single open port (spec: discovery intelligence). */
    data class AdaptiveProbeResult(
        val ok: Boolean,
        val host: String,
        val port: Int,
        val protocol: String = "unknown",
        val protocolFamily: String = "unknown",
        val isPrinterRelated: Boolean = false,
        /**
         * Doc 08 / doc 12 step 4: Rust's verdict that this port's answer described the device
         * (`identifies_as_printer`). The only thing a row may adopt on. `isPrinterRelated` is
         * printer-family evidence and never adoption, and `confidence` is a legacy score that
         * decides nothing.
         */
        val identifiesAsPrinter: Boolean = false,
        /**
         * Doc 08 / doc 12 step 4: Rust chose this report for the row (`adoption::adopt_for_row`),
         * which is the only thing adoption reads. Kotlin never orders reports itself.
         */
        val adopted: Boolean = false,
        val confidence: Int = 0,
        val evidence: List<String> = emptyList(),
        val serviceBanner: String = "",
        val printerIdentityHints: List<String> = emptyList(),
        val endpointPath: String? = null,
        val supportsIpp: Boolean = false,
        val supportsRaw: Boolean = false,
        val supportsLpd: Boolean = false,
        val supportsTls: Boolean = false,
        /** §51.12: an eSCL / AirScan endpoint answered with an eSCL document on this port. */
        val supportsEscl: Boolean = false,
        /** The eSCL path that answered, when one did. */
        val esclPath: String? = null,
        /** §51.5: the host answered an SLPv2 service request on UDP 427 (host-level). */
        val slpAnswered: Boolean = false,
        val reason: String = ""
    )

    data class LpdSendResult(
        val ok: Boolean,
        val host: String,
        val queue: String,
        val timeoutMs: Int,
        val bytesSent: Int,
        /** "failed" | "uncertain" — uncertain = data body sent, final ack lost. */
        val outcome: String = "failed",
        val reason: String,
        val error: String
    )

    data class EndpointClassificationResult(
        val ok: Boolean,
        val classification: String,
        val reason: String,
        val scheme: String,
        val host: String,
        val port: Int,
        val path: String,
        val serviceType: String,
        val protocolHint: String,
        val endpointUrl: String,
        val printerUri: String,
        val error: String = ""
    )

    data class SnmpOidValue(
        val oid: String,
        val value: String,
        val valueType: String,
        val reported: Boolean
    )

    data class SnmpTrayState(
        val index: Int,
        val name: String,
        val state: String,
        val capacity: Int,
        val currentLevel: Int,
        val stateCode: Int
    )

    data class SnmpConsumableState(
        val index: Int,
        val name: String,
        val state: String,
        val level: Int,
        val maxCapacity: Int
    )

    data class SnmpProbeResult(
        val ok: Boolean,
        val classification: String,
        val reason: String,
        val traceRequestId: String,
        val host: String,
        val community: String,
        /** 51.78: true the endpoint answered, null nothing answered or the request never left. */
        val reachable: Boolean? = null,
        val requestCount: Int,
        val sysDescr: String,
        val sysName: String,
        val sysLocation: String,
        val printerName: String,
        val serial: String,
        val model: String,
        val hrDeviceDescr: String,
        val onlineState: String,
        val errorState: String,
        val trayCount: Int,
        val trays: List<SnmpTrayState>,
        val consumables: List<SnmpConsumableState>,
        val oidValues: List<SnmpOidValue>,
        val diagnostics: List<String>,
        val error: String
    )

    data class PjlProbeResult(
        val ok: Boolean,
        val classification: String,
        val reason: String,
        val traceRequestId: String,
        val host: String,
        val port: Int,
        val identity: String,
        /** The answer text from one write carrying INFO ID, INFO STATUS and INFO CONFIG: three
         *  answers on one read, not a status and not a configuration. */
        val answerLines: List<String>,
        val rawResponse: String,
        val error: String
    )

    data class CapabilityModel(
        val copiesSupported: String,
        val paperSizes: List<String>,
        val trays: List<String>,
        val duplexModes: List<String>,
        val colorModes: List<String>,
        val qualityModes: List<String>,
        val mediaTypes: List<String>,
        /**
         * 6.28-6.33 / 32.7: the finishing operations the printer itself reported, under the app's own
         * lowercase names ("staple", "punch", "booklet"...). Empty means it reported none, which is
         * "not reported" - never "this device cannot finish".
         */
        val finishingOptions: List<String> = emptyList(),
        val capabilityTruth: String,
        /** The printer's own default media (IPP media-default) as it answered. Empty = not reported. */
        val mediaDefault: String = "",
        /** The same default in IPP collection form (media-col-default). Empty = not reported. */
        val mediaColDefault: String = ""
    )

    data class MergedTray(
        val source: String,
        val state: String,
        val levelPercent: Int,
        val sourceProtocol: String,
        val mediaName: String = "",
        val mediaType: String = ""
    )

    data class MergedConsumable(
        val name: String,
        val state: String,
        val levelPercent: Int,
        val sourceProtocol: String
    )

    data class MergedCapabilityStatus(
        val ok: Boolean,
        val classification: String,
        val reason: String,
        val traceRequestId: String,
        val onlineTruth: String,
        val reachabilityTruth: String,
        val consumablesTruth: String,
        val trayTruth: String,
        val paperTruth: String,
        val errorTruth: String,
        val capabilityTruth: String,
        val capabilities: CapabilityModel,
        val trays: List<MergedTray>,
        val consumables: List<MergedConsumable>,
        val errors: List<String>,
        val recommendations: List<String>,
        val diagnostics: List<String>,
        val outputTrays: List<MergedOutputTray> = emptyList()
    )

    private data class LoadState(
        val loaded: Boolean,
        val reason: String
    )

    private val loadState: LoadState by lazy {
        runCatching {
            System.loadLibrary("printer_core")
        }.fold(
            onSuccess = {
                Log.i(tag, "Rust core loaded successfully.")
                LoadState(loaded = true, reason = "loaded")
            },
            onFailure = { error ->
                val message = error.message ?: error.javaClass.simpleName
                Log.e(tag, "Rust core failed to load: $message", error)
                LoadState(loaded = false, reason = message)
            }
        )
    }

    private external fun nativeNormalizeIdentity(input: String): String
    private external fun nativeConfidenceScore(normalizedInput: String): Int
    private external fun nativeDetectVendor(normalizedInput: String): String
    private external fun nativeDetectModelFamily(normalizedInput: String): String
    private external fun nativeDisplayBrand(identityText: String): String
    private external fun nativePjlModelFromReply(response: String): String
    private external fun nativeTlsSubjectIdentity(subjectDn: String): String
    private external fun nativeEsclCapabilities(host: String, ports: String, timeoutMs: Int): String
    private external fun nativeEsclCapabilitiesFromXml(xml: String, sourceUrl: String): String
    private external fun nativeTlsIdentityOf(host: String, port: Int, timeoutMs: Int): String
    private external fun nativeAnalyzeIdentity(input: String): String
    private external fun nativeDeviceKindKey(inputJson: String): String
    private external fun nativeLegacyKindKey(inputJson: String): String
    private external fun nativeServiceSummaryKey(inputJson: String): String
    /** E23: same JSON as [nativeAnalyzeIdentity]; a "FWVER=<version>" line in [pjlConfig] fills firmwareVersion. Blank = the one-argument call. */
    private external fun nativeAnalyzeIdentityWithPjl(input: String, pjlConfig: String): String
    private external fun nativeNetworkInfo(factsJson: String): String
    private external fun nativeClassifyEndpoint(
        host: String,
        port: Int,
        path: String,
        serviceType: String,
        protocolHint: String
    ): String
    private external fun nativeIppSetCredentials(
        host: String,
        port: Int,
        user: String,
        password: String
    )
    private external fun nativeIppSetTlsPin(host: String, port: Int, fingerprint: String): Int
    private external fun nativeIppLastTlsFingerprint(host: String, port: Int): String
    private external fun nativeIppLastTlsStatus(host: String, port: Int): String
    private external fun nativeIppGetPrinterAttributes(
        host: String,
        port: Int,
        path: String,
        serviceType: String,
        protocolHint: String,
        requestTraceId: String,
        allowSelfSignedTls: Boolean,
        timeoutMs: Int
    ): String
    private external fun nativeIppGetJobAttributes(
        host: String,
        port: Int,
        path: String,
        serviceType: String,
        protocolHint: String,
        requestTraceId: String,
        jobId: Int,
        allowSelfSignedTls: Boolean,
        timeoutMs: Int
    ): String
    private external fun nativeIppCancelJob(
        host: String,
        port: Int,
        path: String,
        serviceType: String,
        protocolHint: String,
        requestTraceId: String,
        jobId: Int,
        message: String,
        allowSelfSignedTls: Boolean,
        timeoutMs: Int
    ): String

    // Spec 43.3 pull printing. The JNI symbols are written against these exact signatures.
    private external fun nativeIppGetHeldJobs(
        host: String,
        port: Int,
        path: String,
        serviceType: String,
        protocolHint: String,
        requestTraceId: String,
        allowSelfSignedTls: Boolean,
        timeoutMs: Int
    ): String
    private external fun nativeIppReleaseJob(
        host: String,
        port: Int,
        path: String,
        serviceType: String,
        protocolHint: String,
        requestTraceId: String,
        jobId: Int,
        jobPassword: String,
        allowSelfSignedTls: Boolean,
        timeoutMs: Int
    ): String
    private external fun nativeIppPullPrintSupport(attributesJson: String): String

    /**
     * 34.26: the engine's margin rule, over the printer's own margins row. Returns "" when the choice
     * is valid, or the sentence to refuse with - never a code, because the app shows it to a person.
     */
    private external fun nativeValidateMarginChoice(
        marginsJson: String,
        top: Int,
        bottom: Int,
        left: Int,
        right: Int
    ): String

    // Adaptive protocol discovery intelligence (algorithmic, port-agnostic).
    private external fun nativeAdaptiveProbe(
        host: String,
        port: Int,
        timeoutMs: Int
    ): String
    private external fun nativeAdaptiveProbeMany(
        host: String,
        portsJson: String,
        timeoutMs: Int
    ): String
    private external fun nativeIppPrintJob(
        host: String,
        port: Int,
        path: String,
        serviceType: String,
        protocolHint: String,
        requestTraceId: String,
        documentName: String,
        mimeType: String,
        copies: Int,
        jobOptionsJson: String,
        allowSelfSignedTls: Boolean,
        timeoutMs: Int,
        payload: ByteArray
    ): String
    private external fun nativeSnmpProbe(
        host: String,
        community: String,
        requestTraceId: String,
        timeoutMs: Int
    ): String
    private external fun nativeSnmpV3Probe(
        host: String,
        user: String,
        authProtocol: String,
        authPassphrase: String,
        timeoutMs: Int,
        port: Int,
        evidencePorts: String,
        band: String
    ): String
    private external fun nativePjlIdentityIdJson(
        host: String,
        port: Int,
        timeoutMs: Int
    ): String
    private external fun nativePjlProbe(
        host: String,
        port: Int,
        requestTraceId: String,
        timeoutMs: Int
    ): String
    private external fun nativeMergeCapabilityStatus(
        ippResultJson: String,
        snmpResultJson: String,
        pjlResultJson: String,
        requestTraceId: String
    ): String
    private external fun nativeTcpProbe(
        host: String,
        port: Int,
        timeoutMs: Int,
        localAddress: String
    ): String
    private external fun nativeTcpSend(
        host: String,
        port: Int,
        timeoutMs: Int,
        payload: ByteArray
    ): String

    /**
     * 50.13: the same send, with the flag the Rust write loop asks between socket writes. The flag is a Rust
     * AtomicBool whose pointer Kotlin holds; 0 means no flag and behaves exactly like [nativeTcpSend].
     */
    private external fun nativeTcpSendCancelable(
        host: String,
        port: Int,
        timeoutMs: Int,
        payload: ByteArray,
        cancelPointer: Long
    ): String

    /** 50.13: the flag itself. Created here, set from the cancel path, freed by the owner of the send. */
    internal external fun nativeCancelFlagNew(): Long
    internal external fun nativeCancelFlagSet(pointer: Long)
    internal external fun nativeCancelFlagFree(pointer: Long)
    private external fun nativeResolveHost(host: String): String
    private external fun nativeReverseDns(host: String): String
    private external fun nativeReachability(host: String, timeoutMs: Int): String
    private external fun nativeIsPrivateLanHost(host: String): String
    private external fun nativeFieldLogRecord(requestJson: String): String
    private external fun nativeMarkerSupplies(attributesJson: String): String
    private external fun nativeMdnsDiscover(
        serviceTypesJson: String,
        timeoutMs: Int,
        interfaceAddress: String
    ): String
    private external fun nativeStoredMarkerSupplies(capabilitiesJson: String): String
    private external fun nativeMarkerSuppliesInto(
        capabilitiesJson: String,
        attributesJson: String,
        verifiedAtMs: Long
    ): String
    private external fun nativeLpdSend(
        host: String,
        queue: String,
        jobName: String,
        timeoutMs: Int,
        payload: ByteArray
    ): String

    /**
     * Test-only override of [isRuntimeLoaded]. Null in production, so every production read is the real
     * load result and nothing but a test can make the engine look absent. A test that asserts the
     * engine-absent behaviour sets it false and restores null; it never defaults to false.
     */
    @Volatile
    internal var runtimeLoadedOverrideForTest: Boolean? = null

    fun isRuntimeLoaded(): Boolean = runtimeLoadedOverrideForTest ?: loadState.loaded

    fun runtimeStatus(): String = if (loadState.loaded) "RUST_ACTIVE" else "RUST_INACTIVE:${loadState.reason}"

    fun requireRuntimeActive() {
        check(loadState.loaded) {
            "Rust core is required but not loaded: ${loadState.reason}"
        }
    }

    internal fun parseDeviceIdentity(obj: JSONObject?): DeviceIdentity? {
        if (obj == null) return null
        fun str(k: String): String? =
            if (!obj.has(k) || obj.isNull(k)) null else obj.optString(k).trim().ifEmpty { null }
        fun bool(k: String): Boolean? = if (!obj.has(k) || obj.isNull(k)) null else obj.opt(k) as? Boolean
        return DeviceIdentity(
            manufacturer = str("manufacturer"), model = str("model"), serialNumber = str("serialNumber"),
            firmwareVersion = str("firmwareVersion"), deviceDescription = str("deviceDescription"),
            deviceType = str("deviceType"), printerTechnology = str("printerTechnology"),
            color = bool("color"), multifunction = bool("multifunction"), macAddress = str("macAddress"),
            ipAddress = str("ipAddress"), hostname = str("hostname"), connectionType = str("connectionType"),
            reportedDeviceId = str("reportedDeviceId")
        )
    }

    internal fun parseModelBasis(raw: String?): String =
        raw?.takeIf { it == "deviceId" || it == "nameOnly" } ?: "unknown"

    /** "FWVER=<version>" for the PJL-config argument, or "" (the one-argument call) when no version is known. */
    internal fun pjlConfigFor(firmwareVersion: String?): String =
        firmwareVersion?.trim()?.takeIf { it.isNotEmpty() && '\n' !in it && '\r' !in it }?.let { "FWVER=$it" } ?: ""

    internal fun networkFactsJson(f: NetworkFacts): String = JSONObject().apply {
        f.supportedProtocols?.let { put("supportedProtocols", JSONArray(it)) }
        f.openPorts?.let { put("openPorts", JSONArray(it)) }
        f.responseTimeMs?.let { put("responseTimeMs", it) }
        f.lastSeenMs?.let { put("lastSeenMs", it) }
        f.lastSuccessfulCommunicationMs?.let { put("lastSuccessfulCommunicationMs", it) }
        f.signalDbm?.let { put("signalDbm", it) }
    }.toString()

    /** E23: parses the nativeNetworkInfo reply. Null when the text is not a JSON object. */
    internal fun parseNetworkInfo(json: String): NetworkInfo? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        fun present(k: String) = o.has(k) && !o.isNull(k)
        fun text(k: String): String? = if (present(k)) o.optString(k).ifEmpty { null } else null
        fun num(k: String): Number? = if (present(k)) o.opt(k) as? Number else null
        return NetworkInfo(
            supportedProtocols = if (present("supportedProtocols")) o.optJSONArray("supportedProtocols").jsonStringList() else null,
            openPorts = if (present("openPorts")) o.optJSONArray("openPorts")?.let { a ->
                (0 until a.length()).mapNotNull { (a.opt(it) as? Number)?.toInt() }
            } else null,
            responseTimeMs = num("responseTimeMs")?.toLong(),
            lastSeen = text("lastSeen"),
            lastSuccessfulCommunication = text("lastSuccessfulCommunication"),
            signalDbm = num("signalDbm")?.toInt()
        )
    }

    /** E23: null when Rust is not loaded or its reply cannot be read; nothing is filled in. */
    fun networkInfo(facts: NetworkFacts): NetworkInfo? {
        if (!loadState.loaded) return null
        return runCatching { parseNetworkInfo(nativeNetworkInfo(networkFactsJson(facts))) }.getOrNull()
    }

    /**
     * [firmwareVersion] (from the printer's capability query) goes to Rust as a "FWVER=" line; null or blank = one-argument call.
     *
     * One identity implementation, and it is Rust. When the core is not loaded, or the call fails, this throws:
     * a second Kotlin matcher would decide identity on exactly the devices the engine could not read, and nothing
     * downstream could tell its guesses from the engine's answers.
     */
    fun analyzeIdentity(rawInput: String, firmwareVersion: String?): IdentityAnalysis =
        analyzeIdentityInternal(rawInput, pjlConfigFor(firmwareVersion))

    fun analyzeIdentity(rawInput: String): IdentityAnalysis =
        analyzeIdentityInternal(rawInput, "")

    private fun analyzeIdentityInternal(rawInput: String, pjlConfig: String): IdentityAnalysis {
        requireRuntimeActive()
        val input = rawInput.trim()

        return runCatching {
            val rich = runCatching { JSONObject(if (pjlConfig.isEmpty()) nativeAnalyzeIdentity(input) else nativeAnalyzeIdentityWithPjl(input, pjlConfig)) }.getOrNull()
            val normalized = rich?.optString("normalizedIdentity").orEmpty().ifBlank { nativeNormalizeIdentity(input) }
            val vendor = rich?.optString("vendor").orEmpty().ifBlank { nativeDetectVendor(normalized) }
            val modelFamily = rich?.optString("modelFamily").orEmpty().ifBlank { nativeDetectModelFamily(normalized) }
            val confidence = rich?.optInt("confidenceScore", -1)?.takeIf { it >= 0 }
                ?: nativeConfidenceScore(normalized)
            IdentityAnalysis(
                normalizedIdentity = normalized,
                vendor = vendor,
                modelFamily = modelFamily,
                confidenceScore = confidence.coerceIn(0, 100),
                deviceClass = rich?.optString("deviceClass").orEmpty().ifBlank { "Unknown" },
                isLegacy = rich?.optBoolean("isLegacy", false) ?: false,
                isVirtual = rich?.optBoolean("isVirtual", false) ?: false,
                aliasHits = rich?.optJSONArray("aliasHits").jsonStringList(),
                reasons = rich?.optJSONArray("reasons").jsonStringList(),
                backend = Backend.RUST,
                error = null,
                deviceIdentity = parseDeviceIdentity(rich?.optJSONObject("deviceIdentity")),
                unknownIdentityFields = rich?.optJSONArray("unknownIdentityFields")?.jsonStringList(),
                modelBasis = parseModelBasis(rich?.optString("modelBasis"))
            )
        }.getOrElse { error ->
            throw IllegalStateException("Rust identity analysis failed: ${error.message}", error)
        }
    }

    fun normalizeIdentity(input: String): String = analyzeIdentity(input).normalizedIdentity

    fun confidenceScore(normalizedInput: String): Int = analyzeIdentity(normalizedInput).confidenceScore

    fun detectVendor(normalizedInput: String): String = analyzeIdentity(normalizedInput).vendor

    fun detectModelFamily(normalizedInput: String): String = analyzeIdentity(normalizedInput).modelFamily

    /**
     * 51.21/51.24: which kind the card calls this device, decided in the engine (the boundary
     * ruling: a discovery decision lives in Rust). The answer is a stable key, not a sentence: the
     * card's words stay spelled where they already were, so this call cannot drift from them.
     */
    fun deviceKindKey(inputJson: String): String {
        requireRuntimeActive()
        return nativeDeviceKindKey(inputJson)
    }

    /**
     * 6.20/51.21: the fallback answer alone - ports, then the identity text, then the one sentence
     * for "nothing confirmed". [legacyDeviceKind] asks this.
     */
    fun legacyKindKey(inputJson: String): String {
        requireRuntimeActive()
        return nativeLegacyKindKey(inputJson)
    }

    /**
     * 51.16/51.21: the service line for one device, decided in the engine with the kind. Answers
     * `NOTHING_CONFIRMED`, `MANAGED_PRINTER`, or `SERVICES:` and the tokens that answered.
     */
    fun serviceSummaryKey(inputJson: String): String {
        requireRuntimeActive()
        return nativeServiceSummaryKey(inputJson)
    }

    /**
     * The device card's make, decided in the engine (spec 51.2, and the boundary ruling: a decision
     * lives in Rust). The table is a verbatim move of the Kotlin one it replaces, so no card changes
     * value; [displayBrand] is not [detectVendor], which answers the catalog question instead.
     * A missing engine throws, the same rule every other bridged call here follows.
     */
    fun displayBrand(identityText: String): String {
        requireRuntimeActive()
        return nativeDisplayBrand(identityText)
    }

    /**
     * 51.6: the model a `@PJL INFO ID` reply names, or "" when it names none. The parse is a
     * decision, so it is the engine's; Kotlin still owns the socket, the probe guard and the bound.
     */
    fun pjlModelFromReply(response: String): String {
        requireRuntimeActive()
        return nativePjlModelFromReply(response)
    }

    /**
     * 51.8: CN and O out of the subject DN a device presented. One call, because both fields come
     * from the same parse; the certificate itself is still read over Kotlin's TLS socket.
     */
    fun tlsSubjectIdentity(subjectDn: String): Pair<String, String> {
        requireRuntimeActive()
        val raw = nativeTlsSubjectIdentity(subjectDn)
        return try {
            val json = JSONObject(raw)
            json.optString("commonName").orEmpty() to json.optString("organization").orEmpty()
        } catch (error: Exception) {
            throw IllegalStateException("Rust TLS subject parse failed: ${error.message}", error)
        }
    }

    /**
     * 51.8 + 51.40: the certificate [host] presents on [port], as the engine's JSON state - the same
     * shape the PJL identity read answers: {"state":"read","commonName":"...","organization":"..."},
     * {"state":"namedNothing"}, or {"state":"notRead","kind":"...","reason":"..."}. The handshake and
     * the subject walk both run in the engine, and the state is the engine's: a refused port and a
     * device that answered and named nothing must not arrive here as the same thing.
     * [com.mtolba.printerhubpro.network.TlsIdentityReader.parse] turns it into a case, so the state is
     * read in one place and a contract break is loud there instead of showing up as a blank field.
     */
    fun tlsIdentityRead(host: String, port: Int = 443, timeoutMs: Int = 1200): String {
        requireRuntimeActive()
        return nativeTlsIdentityOf(host, port, timeoutMs)
    }

    /**
     * 16/51: the eSCL capability answer for [host], trying [ports] in order. The network read and the
     * XML parse are the engine's (escl::probe_first). An answer with available=false and a reason is
     * the honest result of a device that said nothing - it is not an exception and not a default.
     */
    fun esclCapabilities(host: String, ports: List<Int>, timeoutMs: Int = 1500): String {
        requireRuntimeActive()
        return nativeEsclCapabilities(host, ports.joinToString(","), timeoutMs)
    }

    /** 16/51: the same parse for capability XML the caller already holds. */
    fun esclCapabilitiesFromXml(xml: String, sourceUrl: String): String {
        requireRuntimeActive()
        return nativeEsclCapabilitiesFromXml(xml, sourceUrl)
    }

    fun classifyEndpoint(
        host: String,
        port: Int,
        path: String,
        serviceType: String,
        protocolHint: String
    ): EndpointClassificationResult {
        requireRuntimeActive()
        val rawJson = nativeClassifyEndpoint(
            host = host,
            port = port,
            path = path,
            serviceType = serviceType,
            protocolHint = protocolHint
        )
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        if (obj == null) {
            return EndpointClassificationResult(
                ok = false,
                classification = "Unsupported",
                reason = "Rust endpoint classification returned malformed JSON.",
                scheme = "",
                host = host,
                port = port,
                path = path,
                serviceType = serviceType,
                protocolHint = protocolHint,
                endpointUrl = "",
                printerUri = "",
                error = "Malformed JSON"
            )
        }
        return EndpointClassificationResult(
            ok = obj.optBoolean("ok", false),
            classification = obj.optString("classification", "Unsupported"),
            reason = obj.optString("reason"),
            scheme = obj.optString("scheme"),
            host = obj.optString("host", host),
            port = obj.optInt("port", port),
            path = obj.optString("path", path),
            serviceType = obj.optString("serviceType", serviceType),
            protocolHint = obj.optString("protocolHint", protocolHint),
            endpointUrl = obj.optString("endpointUrl"),
            printerUri = obj.optString("printerUri"),
            error = obj.optString("error")
        )
    }

    fun snmpProbe(
        host: String,
        community: String,
        timeoutMs: Int,
        requestTraceId: String = ""
    ): SnmpProbeResult {
        requireRuntimeActive()
        val traceId = requestTraceId.ifBlank { "SNMP_${System.currentTimeMillis()}" }
        val rawJson = nativeSnmpProbe(
            host = host,
            community = community,
            requestTraceId = traceId,
            timeoutMs = timeoutMs
        )
        return parseSnmpResult(rawJson, host, community, traceId)
    }

    /**
     * §51.9 SNMP v3 identity read, through the engine.
     *
     * The result shape is `SnmpV3Result`, the same one the settings screen already carries. This
     * throws when the engine is not loaded, like every other bridged reader: a v3 probe that cannot
     * run must not read as "the printer has no identity". The credential only goes to a host the
     * engine has accepted as a private-LAN printer.
     */
    fun snmpV3Probe(
        host: String,
        credentials: SnmpV3Credentials,
        evidencePorts: List<Int> = emptyList(),
        band: String = "",
        timeoutMs: Int = 1500,
        port: Int = 161,
        requestTraceId: String = ""
    ): SnmpV3Result {
        requireRuntimeActive()
        val rawJson = nativeSnmpV3Probe(
            host = host,
            user = credentials.user,
            authProtocol = credentials.authProtocol.name,
            authPassphrase = credentials.authPassphrase,
            timeoutMs = timeoutMs,
            port = port,
            evidencePorts = evidencePorts.joinToString(","),
            band = band
        )
        return parseSnmpV3Result(rawJson)
    }

    /** The four fields the engine emits, read by name. A missing field is empty, never invented. */
    private fun parseSnmpV3Result(rawJson: String): SnmpV3Result {
        val obj = runCatching { JSONObject(rawJson) }.getOrElse {
            return SnmpV3Result(reason = "SNMP v3 engine returned no readable JSON")
        }
        val values = linkedMapOf<String, String>()
        obj.optJSONObject("values")?.let { map ->
            map.keys().forEach { key -> values[key] = map.optString(key, "") }
        }
        return SnmpV3Result(
            ok = obj.optBoolean("ok", false),
            engineId = obj.optString("engineId", ""),
            values = values,
            reason = obj.optString("reason", "")
        )
    }

    /**
     * §51.6/§51.40: the identity read through the engine - one UEL, one `@PJL INFO ID`, one UEL - as
     * the engine's own answer, not as a model string.
     *
     * The engine reports what happened as JSON, internally tagged on `state`: `read` with the model it
     * was given, `namedNothing` when the device answered and named no model, and `notRead` with a
     * `kind` of `noAnswer`, `unreachable`, `noHost` or `undecodable` plus a `reason` in prose. The app
     * parses it in `PjlIdentityReader.parse` and switches on the kind, never on the reason.
     *
     * The engine exposes this as its own symbol, `nativePjlIdentityIdJson`, and this app reads only that
     * one: the old `nativePjlIdentityId` and its wrapper are deleted here rather than left as a second
     * way to ask the same question. Empty is no longer a possible answer - "nothing was read" is a
     * state now, not an empty string.
     */
    fun pjlIdentityRead(host: String, port: Int, timeoutMs: Int): String {
        requireRuntimeActive()
        return nativePjlIdentityIdJson(host = host, port = port, timeoutMs = timeoutMs)
    }

    fun pjlProbe(
        host: String,
        port: Int,
        timeoutMs: Int,
        requestTraceId: String = ""
    ): PjlProbeResult {
        requireRuntimeActive()
        val traceId = requestTraceId.ifBlank { "PJL_${System.currentTimeMillis()}" }
        val rawJson = nativePjlProbe(
            host = host,
            port = port,
            requestTraceId = traceId,
            timeoutMs = timeoutMs
        )
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        if (obj == null) {
            return PjlProbeResult(
                ok = false,
                classification = "Limited",
                reason = "Rust PJL probe returned malformed JSON.",
                traceRequestId = traceId,
                host = host,
                port = port,
                identity = "",
                answerLines = emptyList(),
                rawResponse = "",
                error = "Malformed JSON"
            )
        }
        return PjlProbeResult(
            ok = obj.optBoolean("ok", false),
            classification = obj.optString("classification", "Limited"),
            reason = obj.optString("reason"),
            traceRequestId = obj.optString("traceRequestId", traceId),
            host = obj.optString("host", host),
            port = obj.optInt("port", port),
            identity = obj.optString("identity"),
            answerLines = obj.optJSONArray("answerLines").jsonStringList(),
            rawResponse = obj.optString("rawResponse"),
            error = obj.optString("error")
        )
    }

    fun mergeCapabilityStatus(
        ippResultJson: String,
        snmpResultJson: String,
        pjlResultJson: String,
        requestTraceId: String = ""
    ): MergedCapabilityStatus {
        requireRuntimeActive()
        val traceId = requestTraceId.ifBlank { "MERGE_${System.currentTimeMillis()}" }
        val rawJson = nativeMergeCapabilityStatus(
            ippResultJson = ippResultJson,
            snmpResultJson = snmpResultJson,
            pjlResultJson = pjlResultJson,
            requestTraceId = traceId
        )
        return parseMergedCapabilityStatus(rawJson, traceId)
    }

    /**
     * [localAddress] is the address this connection should leave from, when the caller knows it - the
     * interface the sweep chose the range for. Null means the caller has no interface fact, and the
     * connection is made exactly as it was before interfaces were named. It is not defaulted to "":
     * an empty string would be a value pretending to be a fact.
     */
    fun tcpProbe(
        host: String,
        port: Int,
        timeoutMs: Int,
        localAddress: String? = null
    ): TcpProbeResult {
        requireRuntimeActive()
        val rawJson = nativeTcpProbe(
            host = host,
            port = port,
            timeoutMs = timeoutMs,
            localAddress = localAddress.orEmpty()
        )
        return parseTcpProbeReply(rawJson, host, port, timeoutMs)
    }

    /**
     * 51.49: the reply, read. Pure and separate from [tcpProbe] so a JVM test can drive the whole
     * path from an engine reply to the answer a caller branches on without the native library.
     * `reachable` is null when the reply says null or does not carry the field at all - the same
     * shape [ReachabilityResult] uses, and for the same reason: a probe that never ran must not
     * read as a host that did not answer.
     */
    internal fun parseTcpProbeReply(
        rawJson: String,
        host: String,
        port: Int,
        timeoutMs: Int
    ): TcpProbeResult {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return TcpProbeResult(
                ok = false,
                host = host,
                port = port,
                timeoutMs = timeoutMs,
                reachable = null,
                portOpen = false,
                latencyMs = 0,
                reason = "Rust TCP probe returned malformed JSON.",
                error = "Malformed JSON"
            )
        return TcpProbeResult(
            ok = obj.optBoolean("ok", false),
            host = obj.optString("host", host),
            port = obj.optInt("port", port),
            timeoutMs = obj.optInt("timeoutMs", timeoutMs),
            reachable = if (obj.has("reachable") && !obj.isNull("reachable")) {
                obj.optBoolean("reachable")
            } else {
                null
            },
            portOpen = obj.optBoolean("portOpen", false),
            latencyMs = obj.optInt("latencyMs", 0),
            // 51.2a: the five-state answer, as the engine spelled it. Absent reads as unknown.
            state = obj.optString("state"),
            reason = obj.optString("reason"),
            error = obj.optString("error")
        )
    }

    /**
     * Whether a host is on a private LAN: the ranges, the local suffixes and the loopback refusal are
     * the engine's rule (network_trust.rs), held to tools/fixtures/private_lan_hosts.json by a test on
     * each side. Kotlin no longer keeps a copy of it.
     */
    /**
     * Test-only override of [isPrivateLanHost]'s answer. Null in production, so every production read is the
     * engine's. A JVM unit test cannot load the native library, so a test that needs the answer points this at
     * `PrivateLanHostCorpus::answer`, which reads the same fixture the engine's own test is held to.
     */
    internal var privateLanHostOverrideForTest: ((String) -> Boolean)? = null

    fun isPrivateLanHost(host: String): Boolean {
        privateLanHostOverrideForTest?.let { return it(host) }
        requireRuntimeActive()
        return nativeIsPrivateLanHost(host = host).trim().equals("true", ignoreCase = true)
    }

    /**
     * Spec 47.4: one stage result in, the whole opt-in field log out as JSON. What a line may hold,
     * and that nothing is kept while the user has logging off, is the engine's rule (field_log.rs);
     * this is the bridge to it. Empty when the engine refused the request, so the caller keeps what
     * it had instead of writing something the rule forbids.
     */
    fun fieldLogRecord(requestJson: String): String {
        requireRuntimeActive()
        return nativeFieldLogRecord(requestJson)
    }

    fun resolveHost(host: String): HostResolutionResult {
        requireRuntimeActive()
        val rawJson = nativeResolveHost(host = host)
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        if (obj == null) {
            return HostResolutionResult(
                host = host,
                resolved = null,
                addresses = emptyList(),
                reason = "Rust host resolution returned malformed JSON."
            )
        }
        val addresses = mutableListOf<String>()
        val array = obj.optJSONArray("addresses")
        if (array != null) {
            for (index in 0 until array.length()) {
                addresses.add(array.optString(index))
            }
        }
        return HostResolutionResult(
            host = obj.optString("host", host),
            resolved = if (obj.has("resolved") && !obj.isNull("resolved")) {
                obj.optBoolean("resolved")
            } else {
                null
            },
            addresses = addresses,
            reason = obj.optString("reason")
        )
    }

    fun reverseDns(host: String): ReverseDnsResult {
        requireRuntimeActive()
        val rawJson = nativeReverseDns(host = host)
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        if (obj == null) {
            return ReverseDnsResult(
                host = host,
                name = "",
                ok = false,
                reason = "Rust reverse lookup returned malformed JSON."
            )
        }
        return ReverseDnsResult(
            host = obj.optString("host", host),
            name = obj.optString("name"),
            ok = obj.optBoolean("ok", false),
            reason = obj.optString("reason")
        )
    }

    /**
     * Listens for mDNS answers for [timeoutMs] and returns what answered. The caller supplies the
     * interface address - on Android, the network its multicast lock is held for - and the engine
     * does the listening. Read [MdnsDiscoveryResult.listened] before reading [MdnsDiscoveryResult.services].
     */
    fun mdnsDiscover(
        serviceTypes: List<String>,
        timeoutMs: Int,
        interfaceAddress: String
    ): MdnsDiscoveryResult {
        requireRuntimeActive()
        val typesJson = JSONArray()
        serviceTypes.forEach { typesJson.put(it) }
        val rawJson = nativeMdnsDiscover(
            serviceTypesJson = typesJson.toString(),
            timeoutMs = timeoutMs,
            interfaceAddress = interfaceAddress
        )
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return MdnsDiscoveryResult(
                listened = false,
                ok = false,
                reason = "Rust mDNS run returned malformed JSON.",
                services = emptyList()
            )
        val services = mutableListOf<MdnsServiceRecord>()
        val array = obj.optJSONArray("services")
        if (array != null) {
            for (index in 0 until array.length()) {
                val entry = array.optJSONObject(index) ?: continue
                val name = entry.optString("serviceName").trim()
                if (name.isEmpty()) continue
                val txt = mutableListOf<Pair<String, String>>()
                val txtArray = entry.optJSONArray("txt")
                if (txtArray != null) {
                    for (txtIndex in 0 until txtArray.length()) {
                        val pair = txtArray.optJSONObject(txtIndex) ?: continue
                        txt.add(pair.optString("key") to pair.optString("value"))
                    }
                }
                services.add(
                    MdnsServiceRecord(
                        serviceName = name,
                        serviceType = entry.optString("serviceType").trim(),
                        hostAddress = entry.optString("hostAddress").trim(),
                        port = entry.optInt("port", 0),
                        txt = txt,
                        interfaceAddress = entry.optString("interfaceAddress").trim()
                    )
                )
            }
        }
        return MdnsDiscoveryResult(
            listened = obj.optBoolean("listened", false),
            ok = obj.optBoolean("ok", false),
            reason = obj.optString("reason"),
            services = services
        )
    }

    /**
     * The markers a Get-Printer-Attributes answer reported, or null when it reported no usable
     * marker-levels at all - which is not the same as reporting none.
     */
    fun markerSupplies(attributes: List<Pair<String, String>>): List<MarkerSupply>? {
        requireRuntimeActive()
        val rawJson = nativeMarkerSupplies(attributesJson = markerAttributesJson(attributes))
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        return parseMarkerSupplies(obj)
    }

    /** The stored marker answer, or null when none was ever stored. */
    fun storedMarkerSupplies(capabilitiesJson: String): List<MarkerSupply>? {
        requireRuntimeActive()
        val rawJson = nativeStoredMarkerSupplies(capabilitiesJson = capabilitiesJson)
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        return parseMarkerSupplies(obj)
    }

    /**
     * Stores the markers these attributes report into the capabilities JSON, or null when there is
     * nothing to store. The rest of the JSON is kept as it was.
     */
    fun markerSuppliesInto(
        capabilitiesJson: String,
        attributes: List<Pair<String, String>>,
        verifiedAtMs: Long
    ): String? {
        requireRuntimeActive()
        val rawJson = nativeMarkerSuppliesInto(
            capabilitiesJson = capabilitiesJson,
            attributesJson = markerAttributesJson(attributes),
            verifiedAtMs = verifiedAtMs
        )
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        if (!obj.has("capabilitiesJson") || obj.isNull("capabilitiesJson")) return null
        return obj.optString("capabilitiesJson").takeIf { it.isNotBlank() }
    }

    private fun markerAttributesJson(attributes: List<Pair<String, String>>): String {
        val array = JSONArray()
        attributes.forEach { (name, value) ->
            val entry = JSONObject()
            entry.put("name", name)
            entry.put("value", value)
            array.put(entry)
        }
        return array.toString()
    }

    private fun parseMarkerSupplies(obj: JSONObject): List<MarkerSupply>? {
        if (!obj.has("supplies") || obj.isNull("supplies")) return null
        val array = obj.optJSONArray("supplies") ?: return null
        val out = mutableListOf<MarkerSupply>()
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val channel = entry.optString("channel").trim()
            if (channel.isEmpty()) continue
            out.add(
                MarkerSupply(
                    channel = channel,
                    kind = entry.optString("kind", "OTHER"),
                    levelPercent = if (entry.has("levelPercent") && !entry.isNull("levelPercent")) {
                        entry.optInt("levelPercent")
                    } else {
                        null
                    },
                    source = entry.optString("source"),
                    name = entry.optString("name").trim().takeIf { it.isNotEmpty() }
                )
            )
        }
        return out.takeIf { it.isNotEmpty() }
    }

    fun reachability(host: String, timeoutMs: Int): ReachabilityResult {
        requireRuntimeActive()
        val rawJson = nativeReachability(host = host, timeoutMs = timeoutMs)
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        if (obj == null) {
            return ReachabilityResult(
                host = host,
                timeoutMs = timeoutMs,
                reachable = null,
                method = "none",
                icmp = "not attempted",
                latencyMs = 0,
                reason = "Rust reachability returned malformed JSON."
            )
        }
        return ReachabilityResult(
            host = obj.optString("host", host),
            timeoutMs = obj.optInt("timeoutMs", timeoutMs),
            reachable = if (obj.has("reachable") && !obj.isNull("reachable")) {
                obj.optBoolean("reachable")
            } else {
                null
            },
            method = obj.optString("method", "none"),
            icmp = obj.optString("icmp"),
            latencyMs = obj.optInt("latencyMs", 0),
            reason = obj.optString("reason")
        )
    }

    fun tcpSend(
        host: String,
        port: Int,
        timeoutMs: Int,
        payload: ByteArray,
        /**
         * 50.13: the cancel flag for this job, when the caller has one. Null keeps the old call - a caller with
         * no job to cancel (a probe, a preview) does not pay for a flag it will never set.
         */
        cancel: com.mtolba.printerhubpro.printing.SendCancelFlag? = null
    ): TcpSendResult {
        requireRuntimeActive()
        val pointer = cancel?.pointer ?: 0L
        val rawJson = if (pointer != 0L) {
            nativeTcpSendCancelable(
                host = host,
                port = port,
                timeoutMs = timeoutMs,
                payload = payload,
                cancelPointer = pointer
            )
        } else {
            nativeTcpSend(
                host = host,
                port = port,
                timeoutMs = timeoutMs,
                payload = payload
            )
        }
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        if (obj == null) {
            return TcpSendResult(
                ok = false,
                host = host,
                port = port,
                timeoutMs = timeoutMs,
                bytesSent = 0,
                reason = "Rust TCP send returned malformed JSON.",
                error = "Malformed JSON"
            )
        }
        return TcpSendResult(
            ok = obj.optBoolean("ok", false),
            host = obj.optString("host", host),
            port = obj.optInt("port", port),
            timeoutMs = obj.optInt("timeoutMs", timeoutMs),
            bytesSent = obj.optInt("bytesSent", 0),
            outcome = obj.optString("outcome", "failed"),
            reason = obj.optString("reason"),
            error = obj.optString("error")
        )
    }

    /**
     * Adaptive protocol probe (algorithmic, port-agnostic): behavioral signatures
     * classify ANY open port as ipp/lpd/http/tls/raw-candidate/unknown with evidence.
     * Safe by contract: only read-only probes are ever sent (no print data).
     */
    fun adaptiveProbe(host: String, port: Int, timeoutMs: Int): AdaptiveProbeResult {
        requireRuntimeActive()
        val obj = runCatching { JSONObject(nativeAdaptiveProbe(host, port, timeoutMs)) }.getOrNull()
            ?: return AdaptiveProbeResult(ok = false, host = host, port = port, reason = "Malformed adaptive probe JSON")
        return AdaptiveProbeResult(
            ok = obj.optBoolean("ok", true),
            host = obj.optString("host", host),
            port = obj.optInt("port", port),
            protocol = obj.optString("protocol", "unknown"),
            protocolFamily = obj.optString("protocolFamily", "unknown"),
            isPrinterRelated = obj.optBoolean("isPrinterRelated", false),
            identifiesAsPrinter = obj.optBoolean("identifiesAsPrinter", false),
            adopted = obj.optBoolean("adopted", false),
            confidence = obj.optInt("confidence", 0),
            evidence = obj.optJSONArray("evidence")?.let { arr ->
                buildList { for (i in 0 until arr.length()) add(arr.optString(i)) }
            } ?: emptyList(),
            serviceBanner = obj.optString("serviceBanner"),
            printerIdentityHints = obj.optJSONArray("printerIdentityHints")?.let { arr ->
                buildList { for (i in 0 until arr.length()) add(arr.optString(i)) }
            } ?: emptyList(),
            endpointPath = obj.optString("endpointPath").ifBlank { null },
            supportsIpp = obj.optBoolean("supportsIpp", false),
            supportsRaw = obj.optBoolean("supportsRaw", false),
            supportsLpd = obj.optBoolean("supportsLpd", false),
            supportsTls = obj.optBoolean("supportsTls", false),
            supportsEscl = obj.optBoolean("supportsEscl", false),
            esclPath = obj.optString("esclPath").ifBlank { null },
            slpAnswered = obj.optBoolean("slpAnswered", false),
            reason = obj.optString("reason")
        )
    }

    fun adaptiveProbeMany(host: String, ports: List<Int>, timeoutMs: Int): List<AdaptiveProbeResult> {
        requireRuntimeActive()
        val portsJson = org.json.JSONArray(ports.map { it.coerceIn(1, 65535) }).toString()
        // The engine answers with a JSON array of reports (`lib.rs`,
        // nativeAdaptiveProbeMany), and a single object only when it refuses the arguments.
        // Parsing the array as an object threw, was swallowed, and returned an empty list: that
        // is why no adaptive probe finding ever reached adoption.
        val raw = runCatching { nativeAdaptiveProbeMany(host, portsJson, timeoutMs) }.getOrNull()
            ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                add(
                    AdaptiveProbeResult(
                        ok = item.optBoolean("ok", true),
                        host = item.optString("host", host),
                        port = item.optInt("port", 0),
                        protocol = item.optString("protocol", "unknown"),
                        protocolFamily = item.optString("protocolFamily", "unknown"),
                        isPrinterRelated = item.optBoolean("isPrinterRelated", false),
                        identifiesAsPrinter = item.optBoolean("identifiesAsPrinter", false),
                        adopted = item.optBoolean("adopted", false),
                        confidence = item.optInt("confidence", 0),
                        evidence = item.optJSONArray("evidence")?.let { a ->
                            buildList { for (j in 0 until a.length()) add(a.optString(j)) }
                        } ?: emptyList(),
                        serviceBanner = item.optString("serviceBanner"),
                        printerIdentityHints = item.optJSONArray("printerIdentityHints")?.let { a ->
                            buildList { for (j in 0 until a.length()) add(a.optString(j)) }
                        } ?: emptyList(),
                        endpointPath = item.optString("endpointPath").ifBlank { null },
                        supportsIpp = item.optBoolean("supportsIpp", false),
                        supportsRaw = item.optBoolean("supportsRaw", false),
                        supportsLpd = item.optBoolean("supportsLpd", false),
                        supportsTls = item.optBoolean("supportsTls", false),
                        supportsEscl = item.optBoolean("supportsEscl", false),
                        esclPath = item.optString("esclPath").ifBlank { null },
                        slpAnswered = item.optBoolean("slpAnswered", false),
                        reason = item.optString("reason")
                    )
                )
            }
        }
    }

    fun lpdSend(
        host: String,
        queue: String,
        jobName: String,
        timeoutMs: Int,
        payload: ByteArray
    ): LpdSendResult {
        requireRuntimeActive()
        val rawJson = nativeLpdSend(
            host = host,
            queue = queue,
            jobName = jobName,
            timeoutMs = timeoutMs,
            payload = payload
        )
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        if (obj == null) {
            return LpdSendResult(
                ok = false,
                host = host,
                queue = queue,
                timeoutMs = timeoutMs,
                bytesSent = 0,
                reason = "Rust LPD send returned malformed JSON.",
                error = "Malformed JSON"
            )
        }
        return LpdSendResult(
            ok = obj.optBoolean("ok", false),
            host = obj.optString("host", host),
            queue = obj.optString("queue", queue),
            timeoutMs = obj.optInt("timeoutMs", timeoutMs),
            bytesSent = obj.optInt("bytesSent", 0),
            outcome = obj.optString("outcome", "failed"),
            reason = obj.optString("reason"),
            error = obj.optString("error")
        )
    }

    /**
     * Registers (or clears, when both are empty) the HTTP Basic credentials the Rust
     * engine attaches to every IPP request sent to host:port. Call with the DECRYPTED
     * credential right before an IPP operation. Failures are swallowed on purpose:
     * a missing credential must never crash printing, the printer will answer 401 and
     * the result reason says so.
     */
    fun setIppCredentials(host: String, port: Int, user: String, password: String) {
        if (host.isBlank()) return
        runCatching { nativeIppSetCredentials(host, port, user, password) }
            .onFailure { Log.w(tag, "setIppCredentials failed: ${it.javaClass.simpleName}") }
    }

    /**
     * Spec 42: what happened when the engine was handed a pin. Three states, never two.
     * [Pinned] is the engine saying it will enforce it, [Rejected] is the engine refusing the
     * arguments, and [EngineFailed] is us never getting an answer at all. Only [Pinned] may be
     * reported as a saved pin: a pin the engine was never told about is not in force, however
     * happily the store recorded it. This is the pattern the rest of the app already uses for a
     * failed call - health()'s "Health check failed" branch, ArpTableReader's readable=false with
     * a reason, SnmpV3Client's reason field, scanPlan's named engine errors - brought to the one
     * place where being wrong is a security claim rather than a missing row.
     */
    sealed class TlsPinOutcome {
        object Pinned : TlsPinOutcome()
        data class Rejected(val reason: String) : TlsPinOutcome()
        data class EngineFailed(val reason: String) : TlsPinOutcome()
    }

    /** Spec 42: trust [fingerprint] (SHA-256 hex) for host:port; blank clears. Says which of the three happened. */
    fun setIppTlsPinOutcome(host: String, port: Int, fingerprint: String): TlsPinOutcome {
        if (host.isBlank()) return TlsPinOutcome.Rejected("HOST_REQUIRED")
        if (!isRuntimeLoaded()) return TlsPinOutcome.EngineFailed("ENGINE_UNAVAILABLE")
        return runCatching {
            if (nativeIppSetTlsPin(host, port, fingerprint) == 1) {
                TlsPinOutcome.Pinned
            } else {
                TlsPinOutcome.Rejected("ENGINE_REFUSED")
            }
        }.getOrElse { error ->
            TlsPinOutcome.EngineFailed(error.message.orEmpty().ifBlank { error.javaClass.simpleName })
        }
    }

    /**
     * The lossy form of [setIppTlsPinOutcome]: false covers both "the engine refused" and "the
     * engine was never asked". It fails closed, but it cannot say which, so it is not what a
     * caller uses when the answer is recorded or shown.
     */
    fun setIppTlsPin(host: String, port: Int, fingerprint: String): Boolean =
        when (val outcome = setIppTlsPinOutcome(host, port, fingerprint)) {
            TlsPinOutcome.Pinned -> true
            is TlsPinOutcome.Rejected -> false
            is TlsPinOutcome.EngineFailed -> {
                Log.w(tag, "setIppTlsPin: engine could not be told (${outcome.reason}); the pin is not in force")
                false
            }
        }

    /** Spec 42: the fingerprint the last handshake presented, or the reason there is none. */
    sealed class TlsFingerprintOutcome {
        data class Seen(val fingerprint: String) : TlsFingerprintOutcome()
        object NoneSeen : TlsFingerprintOutcome()
        data class EngineFailed(val reason: String) : TlsFingerprintOutcome()
    }

    fun lastIppTlsFingerprintOutcome(host: String, port: Int): TlsFingerprintOutcome {
        if (host.isBlank()) return TlsFingerprintOutcome.NoneSeen
        if (!isRuntimeLoaded()) return TlsFingerprintOutcome.EngineFailed("ENGINE_UNAVAILABLE")
        return runCatching { nativeIppLastTlsFingerprint(host, port) }.fold(
            onSuccess = { fingerprint ->
                if (fingerprint.isBlank()) TlsFingerprintOutcome.NoneSeen
                else TlsFingerprintOutcome.Seen(fingerprint)
            },
            onFailure = { error ->
                TlsFingerprintOutcome.EngineFailed(error.message.orEmpty().ifBlank { error.javaClass.simpleName })
            }
        )
    }

    /** The lossy form of [lastIppTlsFingerprintOutcome]: "" covers "none seen" and "never asked". */
    fun lastIppTlsFingerprint(host: String, port: Int): String =
        when (val outcome = lastIppTlsFingerprintOutcome(host, port)) {
            is TlsFingerprintOutcome.Seen -> outcome.fingerprint
            is TlsFingerprintOutcome.EngineFailed -> {
                Log.w(tag, "lastIppTlsFingerprint: engine could not be asked (${outcome.reason})")
                ""
            }
            TlsFingerprintOutcome.NoneSeen -> ""
        }

    /**
     * Spec 42: what the last TLS handshake to host:port showed. [expired] is null when the
     * certificate's end date was never read (unknown is not "valid"). [code] is
     * [TLS_PIN_MISMATCH_CODE] when the certificate no longer matches the saved pin; key the
     * mandatory warning on it, not on any message text.
     */
    data class TlsStatus(
        val fingerprint: String,
        val notAfter: String,
        val expired: Boolean?,
        val pinned: Boolean,
        val pinMismatch: Boolean,
        val code: String,
        val pinnedFingerprint: String,
        val presentedFingerprint: String
    )

    const val TLS_PIN_MISMATCH_CODE = "TLS_PIN_MISMATCH"

    /** Spec 42: the last handshake's record, or the reason there is none. */
    sealed class TlsStatusOutcome {
        data class Present(val status: TlsStatus) : TlsStatusOutcome()
        object NoHandshake : TlsStatusOutcome()
        data class EngineFailed(val reason: String) : TlsStatusOutcome()
    }

    /**
     * The mandatory TLS warning keys on this, so "we could not read the handshake" must not be
     * the same value as "no handshake has happened yet": the first is a warning that cannot be
     * given, the second is a normal state before the first print.
     */
    fun ippLastTlsStatusOutcome(host: String, port: Int): TlsStatusOutcome {
        if (host.isBlank()) return TlsStatusOutcome.NoHandshake
        if (!isRuntimeLoaded()) return TlsStatusOutcome.EngineFailed("ENGINE_UNAVAILABLE")
        return runCatching {
            val json = JSONObject(nativeIppLastTlsStatus(host, port))
            TlsStatus(
                fingerprint = json.optString("fingerprint", ""),
                notAfter = json.optString("notAfter", ""),
                expired = if (json.isNull("expired")) null else json.optBoolean("expired"),
                pinned = json.optBoolean("pinned", false),
                pinMismatch = json.optBoolean("pinMismatch", false),
                code = json.optString("code", ""),
                pinnedFingerprint = json.optString("pinnedFingerprint", ""),
                presentedFingerprint = json.optString("presentedFingerprint", "")
            )
        }.fold(
            onSuccess = { status ->
                if (status.fingerprint.isBlank()) TlsStatusOutcome.NoHandshake
                else TlsStatusOutcome.Present(status)
            },
            onFailure = { error ->
                TlsStatusOutcome.EngineFailed(error.message.orEmpty().ifBlank { error.javaClass.simpleName })
            }
        )
    }

    /** The lossy form of [ippLastTlsStatusOutcome]: null covers "no handshake" and "never asked". */
    fun ippLastTlsStatus(host: String, port: Int): TlsStatus? =
        (ippLastTlsStatusOutcome(host, port) as? TlsStatusOutcome.Present)?.status

    fun ippGetPrinterAttributes(
        endpoint: IppEndpoint,
        timeoutMs: Int,
        requestTraceId: String = ""
    ): IppOperationResult {
        requireRuntimeActive()
        val traceId = requestTraceId.ifBlank { "IPP_GPA_${System.currentTimeMillis()}" }
        val responseJson = nativeIppGetPrinterAttributes(
            host = endpoint.host,
            port = endpoint.port,
            path = endpoint.path,
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            requestTraceId = traceId,
            allowSelfSignedTls = endpoint.allowSelfSignedTls,
            timeoutMs = timeoutMs
        )
        return parseIppResult(responseJson, "Get-Printer-Attributes")
    }

    fun ippGetJobAttributes(
        endpoint: IppEndpoint,
        jobId: Int,
        timeoutMs: Int,
        requestTraceId: String = ""
    ): IppOperationResult {
        requireRuntimeActive()
        val traceId = requestTraceId.ifBlank { "IPP_GJA_${System.currentTimeMillis()}" }
        val responseJson = nativeIppGetJobAttributes(
            host = endpoint.host,
            port = endpoint.port,
            path = endpoint.path,
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            requestTraceId = traceId,
            jobId = jobId,
            allowSelfSignedTls = endpoint.allowSelfSignedTls,
            timeoutMs = timeoutMs
        )
        return parseIppResult(responseJson, "Get-Job-Attributes")
    }

    fun ippCancelJob(
        endpoint: IppEndpoint,
        jobId: Int,
        message: String,
        timeoutMs: Int,
        requestTraceId: String = ""
    ): IppOperationResult {
        requireRuntimeActive()
        val traceId = requestTraceId.ifBlank { "IPP_CANCEL_${System.currentTimeMillis()}" }
        val responseJson = nativeIppCancelJob(
            host = endpoint.host,
            port = endpoint.port,
            path = endpoint.path,
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            requestTraceId = traceId,
            jobId = jobId,
            message = message,
            allowSelfSignedTls = endpoint.allowSelfSignedTls,
            timeoutMs = timeoutMs
        )
        return parseIppResult(responseJson, "Cancel-Job")
    }

    /** Spec 43.3: the jobs this printer is holding, so the user can pick one and release it. */
    fun ippGetHeldJobs(
        endpoint: IppEndpoint,
        timeoutMs: Int,
        requestTraceId: String = ""
    ): HeldJobsResult {
        requireRuntimeActive()
        val traceId = requestTraceId.ifBlank { "IPP_HELD_${System.currentTimeMillis()}" }
        val responseJson = nativeIppGetHeldJobs(
            host = endpoint.host,
            port = endpoint.port,
            path = endpoint.path,
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            requestTraceId = traceId,
            allowSelfSignedTls = endpoint.allowSelfSignedTls,
            timeoutMs = timeoutMs
        )
        return parseHeldJobs(responseJson, "Get-Jobs")
    }

    /**
     * Spec 43.3: release one held job. The Rust side refuses a PIN over plain ipp and over an
     * untrusted self-signed certificate; those come back as a reason the screen explains, never as a
     * silent success.
     */
    fun ippReleaseJob(
        endpoint: IppEndpoint,
        jobId: Int,
        jobPassword: String,
        timeoutMs: Int,
        requestTraceId: String = ""
    ): IppOperationResult {
        requireRuntimeActive()
        val traceId = requestTraceId.ifBlank { "IPP_RELEASE_${System.currentTimeMillis()}" }
        val responseJson = nativeIppReleaseJob(
            host = endpoint.host,
            port = endpoint.port,
            path = endpoint.path,
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            requestTraceId = traceId,
            jobId = jobId,
            jobPassword = jobPassword,
            allowSelfSignedTls = endpoint.allowSelfSignedTls,
            timeoutMs = timeoutMs
        )
        return parseIppResult(responseJson, "Release-Job")
    }

    /**
     * Spec 43.3: does this printer actually announce held jobs and PIN release. [attributesJson] is
     * the attributes array of a Get-Printer-Attributes result, passed through unchanged so the answer
     * comes from the printer and not from a guess.
     */
    /**
     * 34.26: is this margin one the printer advertised? [marginsJson] is the margins row from the
     * printer's own capabilities, exactly as stored; the four values are in hundredths of a millimetre,
     * one per edge. Empty means the choice is valid; anything else is the sentence to refuse with, and
     * the job must not be sent - the engine's own rule answers it, so the app and the engine cannot
     * disagree about what is valid.
     */
    fun validateMarginChoice(marginsJson: String, top: Int, bottom: Int, left: Int, right: Int): String {
        requireRuntimeActive()
        return nativeValidateMarginChoice(marginsJson, top, bottom, left, right)
    }

    fun ippPullPrintSupport(attributesJson: String): PullPrintSupport {
        requireRuntimeActive()
        return parsePullPrintSupport(nativeIppPullPrintSupport(attributesJson))
    }

    /** The job-options object sent to the native layer. Optional fields are absent unless set. */
    internal fun ippJobOptionsJson(jobOptions: IppJobOptions): String = JSONObject().apply {
            put("media", jobOptions.media)
            put("mediaSource", jobOptions.mediaSource)
            put("sides", jobOptions.sides)
            put("printColorMode", jobOptions.printColorMode)
            put("printQuality", jobOptions.printQuality)
            put("printScaling", jobOptions.printScaling)
            put("pageRange", jobOptions.pageRange)
            put("orientation", jobOptions.orientation)
            put("mediaType", jobOptions.mediaType)
            if (jobOptions.jobPassword.isNotEmpty()) put("jobPassword", jobOptions.jobPassword)
            if (jobOptions.jobHoldUntil.isNotEmpty()) put("jobHoldUntil", jobOptions.jobHoldUntil)
            if (jobOptions.jobAccountId.isNotEmpty()) put("jobAccountId", jobOptions.jobAccountId)
            if (jobOptions.jobAccountingUserId.isNotEmpty()) put("jobAccountingUserId", jobOptions.jobAccountingUserId)
            if (jobOptions.securePrintRequested) put("securePrintRequested", true)
            if (jobOptions.idempotencyKey.isNotEmpty()) put("idempotencyKey", jobOptions.idempotencyKey)
            if (jobOptions.resendUncertain) put("resendUncertain", true)
            if (jobOptions.allowPlaintextDocument) put("allowPlaintextDocument", true)
            // 34.26: the margin travels as the four media-col members, in hundredths, or not at all.
            // marginMm and marginsPreset are gone: one way to express a margin, and it is this one.
            jobOptions.marginTop?.let { put("marginTop", it) }
            jobOptions.marginBottom?.let { put("marginBottom", it) }
            jobOptions.marginLeft?.let { put("marginLeft", it) }
            jobOptions.marginRight?.let { put("marginRight", it) }
            // The paper's millimetres, which the engine needs to write media-size inside media-col.
            jobOptions.mediaWidthMm?.let { put("mediaWidthMm", it) }
            jobOptions.mediaHeightMm?.let { put("mediaHeightMm", it) }
            // 6.19: sent only when the user asked for more than one page per side.
            jobOptions.pagesPerSheet?.takeIf { it > 1 }?.let { put("pagesPerSheet", it) }
            // 6.27: sent only when this job has a collation word to send.
            if (jobOptions.collate.isNotEmpty()) put("collate", jobOptions.collate)
            // 6.27: a list, because finishings is a 1setOf attribute in IPP. Absent when empty: the
            // engine must be able to tell "no finishing asked for" from "finishing named, none mapped".
            if (jobOptions.finishings.isNotEmpty()) put("finishings", JSONArray(jobOptions.finishings))
            // 34.26.b: the requested order, and the list the printer advertised so the engine can check it.
            if (jobOptions.pageDelivery.isNotEmpty()) put("pageDelivery", jobOptions.pageDelivery)
            if (jobOptions.pageDeliverySupported.isNotEmpty()) {
                put("pageDeliverySupported", JSONArray(jobOptions.pageDeliverySupported))
            }
        }.toString()

    fun ippPrintJob(
        endpoint: IppEndpoint,
        documentName: String,
        mimeType: String,
        copies: Int,
        jobOptions: IppJobOptions = IppJobOptions(),
        payload: ByteArray,
        timeoutMs: Int,
        requestTraceId: String = ""
    ): IppOperationResult {
        requireRuntimeActive()
        val traceId = requestTraceId.ifBlank { "IPP_PRINT_${System.currentTimeMillis()}" }
        val optionsJson = ippJobOptionsJson(jobOptions)
        val responseJson = nativeIppPrintJob(
            host = endpoint.host,
            port = endpoint.port,
            path = endpoint.path,
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            requestTraceId = traceId,
            documentName = documentName,
            mimeType = mimeType,
            copies = copies.coerceIn(1, 999),
            jobOptionsJson = optionsJson,
            allowSelfSignedTls = endpoint.allowSelfSignedTls,
            timeoutMs = timeoutMs,
            payload = payload
        )
        return parseIppResult(responseJson, "Print-Job")
    }

    internal fun parseHeldJobs(rawJson: String, fallbackOperation: String = "Get-Jobs"): HeldJobsResult {
        val obj = runCatching { JSONObject(rawJson) }.getOrElse { error ->
            return HeldJobsResult(
                ok = false,
                operation = fallbackOperation,
                classification = "Unsupported",
                reason = "Rust returned malformed held-jobs payload: ${error.message}",
                error = error.message ?: "Malformed JSON",
                endpointUrl = "",
                printerUri = "",
                ippStatusCode = -1,
                ippStatusText = "",
                outcome = "failed",
                jobs = emptyList()
            )
        }
        val jobsJson = obj.optJSONArray("jobs") ?: JSONArray()
        val jobs = buildList {
            for (i in 0 until jobsJson.length()) {
                val item = jobsJson.optJSONObject(i) ?: continue
                val reasonsJson = item.optJSONArray("jobStateReasons") ?: JSONArray()
                val reasons = buildList {
                    for (r in 0 until reasonsJson.length()) add(reasonsJson.optString(r))
                }
                add(
                    HeldJob(
                        jobId = item.optInt("jobId", -1),
                        jobName = item.optString("jobName"),
                        jobState = item.optString("jobState"),
                        jobStateReasons = reasons,
                        jobHoldUntil = item.optString("jobHoldUntil"),
                        user = item.optString("user"),
                        sizeKOctets = item.optInt("sizeKOctets", -1)
                    )
                )
            }
        }
        return HeldJobsResult(
            ok = obj.optBoolean("ok", false),
            operation = obj.optString("operation", fallbackOperation),
            classification = obj.optString("classification", "Unsupported"),
            reason = obj.optString("reason"),
            error = obj.optString("error"),
            endpointUrl = obj.optString("endpointUrl"),
            printerUri = obj.optString("printerUri"),
            ippStatusCode = obj.optInt("ippStatusCode", -1),
            ippStatusText = obj.optString("ippStatusText"),
            outcome = obj.optString("outcome", "failed"),
            jobs = jobs
        )
    }

    internal fun parsePullPrintSupport(rawJson: String): PullPrintSupport {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return PullPrintSupport(pullPrintSupported = false, pinReleaseSupported = false, malformed = true)
        return PullPrintSupport(
            pullPrintSupported = obj.optBoolean("pullPrintSupported", false),
            pinReleaseSupported = obj.optBoolean("pinReleaseSupported", false),
            malformed = false
        )
    }

    private fun parseIppResult(rawJson: String, fallbackOperation: String): IppOperationResult {
        val obj = runCatching { JSONObject(rawJson) }.getOrElse { error ->
            return IppOperationResult(
                ok = false,
                operation = fallbackOperation,
                traceRequestId = "",
                classification = "Unsupported",
                reason = "Rust returned malformed IPP payload: ${error.message}",
                scheme = "",
                host = "",
                port = 0,
                path = "",
                endpointUrl = "",
                printerUri = "",
                serviceType = "",
                protocolHint = "",
                httpStatus = 0,
                ippStatusCode = -1,
                ippStatusText = "",
                requestId = 0,
                tcpReachable = false,
                httpPostCount = 0,
                requestHasCopies = false,
                requestHasMediaSource = false,
                requestHasSides = false,
                requestHasPrintColorMode = false,
                requestHasPrintQuality = false,
                requestHasPrintScaling = false,
                requestHasPageRanges = false,
                requestedCopies = 0,
                copiesSupportedReported = false,
                copiesSupportedValues = "",
                attributes = emptyList(),
                jobId = -1,
                error = error.message ?: "Malformed JSON"
            )
        }
        val attrsJson = obj.optJSONArray("attributes") ?: JSONArray()
        val attributes = buildList {
            for (i in 0 until attrsJson.length()) {
                val item = attrsJson.optJSONObject(i) ?: continue
                add(
                    IppAttribute(
                        group = item.optString("group"),
                        name = item.optString("name"),
                        value = item.optString("value"),
                        valueTag = item.optString("valueTag")
                    )
                )
            }
        }
        return IppOperationResult(
            ok = obj.optBoolean("ok", false),
            operation = obj.optString("operation", fallbackOperation),
            traceRequestId = obj.optString("traceRequestId"),
            classification = obj.optString("classification", "Unsupported"),
            reason = obj.optString("reason"),
            scheme = obj.optString("scheme"),
            host = obj.optString("host"),
            port = obj.optInt("port", 0),
            path = obj.optString("path"),
            endpointUrl = obj.optString("endpointUrl"),
            printerUri = obj.optString("printerUri"),
            serviceType = obj.optString("serviceType"),
            protocolHint = obj.optString("protocolHint"),
            httpStatus = obj.optInt("httpStatus", 0),
            ippStatusCode = obj.optInt("ippStatusCode", -1),
            ippStatusText = obj.optString("ippStatusText"),
            requestId = obj.optInt("requestId", 0),
            tcpReachable = obj.optBoolean("tcpReachable", false),
            httpPostCount = obj.optInt("httpPostCount", 0),
            requestHasCopies = obj.optBoolean("requestHasCopies", false),
            requestHasMediaSource = obj.optBoolean("requestHasMediaSource", false),
            requestHasSides = obj.optBoolean("requestHasSides", false),
            requestHasPrintColorMode = obj.optBoolean("requestHasPrintColorMode", false),
            requestHasPrintQuality = obj.optBoolean("requestHasPrintQuality", false),
            requestHasPrintScaling = obj.optBoolean("requestHasPrintScaling", false),
            requestHasPageRanges = obj.optBoolean("requestHasPageRanges", false),
            requestHasOrientationRequested = obj.optBoolean("requestHasOrientationRequested", false),
            requestHasMediaType = obj.optBoolean("requestHasMediaType", false),
            orientationRequestedNote = obj.optString("orientationRequestedNote"),
            requestedCopies = obj.optInt("requestedCopies", 0),
            copiesSupportedReported = obj.optBoolean("copiesSupportedReported", false),
            copiesSupportedValues = obj.optString("copiesSupportedValues"),
            attributes = attributes,
            jobId = obj.optInt("jobId", -1),
            jobState = obj.optInt("jobState", -1),
            outcome = obj.optString("outcome", "failed"),
            error = obj.optString("error"),
            transportEncrypted = obj.optBoolean("transportEncrypted", false),
            transportNote = obj.optString("transportNote"),
            attributesTruncated = obj.optBoolean("attributesTruncated", false),
            mediaColReady = parseMediaColReady(obj.optJSONArray("mediaColReady")),
            mediaReady = obj.optJSONArray("mediaReady").jsonStringList(),
            ignoredAttributes = parseIgnoredAttributes(obj.optJSONArray("ignoredAttributes"))
        )
    }

    /** Names only; blanks and non-strings are dropped, order kept, duplicates removed. */
    internal fun parseIgnoredAttributes(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val name = (arr.opt(i) as? String)?.trim().orEmpty()
                if (name.isNotEmpty() && name !in this) add(name)
            }
        }
    }

    internal fun parseMediaColReady(arr: JSONArray?): List<MediaColReadyEntry> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val source = item.optString("mediaSource").trim()
                if (source.isEmpty()) continue
                val w = if (item.has("mediaWeightGsm")) item.optInt("mediaWeightGsm", -1) else -1
                add(MediaColReadyEntry(source, w.takeIf { it > 0 }))
            }
        }
    }

    private fun parseSnmpResult(
        rawJson: String,
        fallbackHost: String,
        fallbackCommunity: String,
        traceId: String
    ): SnmpProbeResult {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        if (obj == null) {
            return SnmpProbeResult(
                ok = false,
                classification = "Limited",
                reason = "Rust SNMP probe returned malformed JSON.",
                traceRequestId = traceId,
                host = fallbackHost,
                community = fallbackCommunity,
                reachable = false,
                requestCount = 0,
                sysDescr = "",
                sysName = "",
                sysLocation = "",
                printerName = "",
                serial = "",
                model = "",
                hrDeviceDescr = "",
                onlineState = "NOT_REPORTED",
                errorState = "NOT_REPORTED",
                trayCount = 0,
                trays = emptyList(),
                consumables = emptyList(),
                oidValues = emptyList(),
                diagnostics = emptyList(),
                error = "Malformed JSON"
            )
        }
        val oidValues = obj.optJSONArray("oidValues")
        val trays = obj.optJSONArray("trays")
        val consumables = obj.optJSONArray("consumables")
        return SnmpProbeResult(
            ok = obj.optBoolean("ok", false),
            classification = obj.optString("classification", "Limited"),
            reason = obj.optString("reason"),
            traceRequestId = obj.optString("traceRequestId", traceId),
            host = obj.optString("host", fallbackHost),
            community = obj.optString("community", fallbackCommunity),
            // 51.78: null is the engine saying it never got an answer, and it must not be read as
            // a device that is not there.
            reachable = if (obj.has("reachable") && !obj.isNull("reachable")) {
                obj.optBoolean("reachable")
            } else {
                null
            },
            requestCount = obj.optInt("requestCount", 0),
            sysDescr = obj.optString("sysDescr"),
            sysName = obj.optString("sysName"),
            sysLocation = obj.optString("sysLocation"),
            printerName = obj.optString("printerName"),
            serial = obj.optString("serial"),
            model = obj.optString("model"),
            hrDeviceDescr = obj.optString("hrDeviceDescr"),
            onlineState = obj.optString("onlineState", "NOT_REPORTED"),
            errorState = obj.optString("errorState", "NOT_REPORTED"),
            trayCount = obj.optInt("trayCount", 0),
            trays = buildList {
                if (trays != null) {
                    for (i in 0 until trays.length()) {
                        val item = trays.optJSONObject(i) ?: continue
                        add(
                            SnmpTrayState(
                                index = item.optInt("index", i + 1),
                                name = item.optString("name", "Tray ${i + 1}"),
                                state = item.optString("state", "NOT_REPORTED"),
                                capacity = item.optInt("capacity", -1),
                                currentLevel = item.optInt("currentLevel", -1),
                                stateCode = item.optInt("stateCode", -1)
                            )
                        )
                    }
                }
            },
            consumables = buildList {
                if (consumables != null) {
                    for (i in 0 until consumables.length()) {
                        val item = consumables.optJSONObject(i) ?: continue
                        add(
                            SnmpConsumableState(
                                index = item.optInt("index", i + 1),
                                name = item.optString("name", "Supply ${i + 1}"),
                                state = item.optString("state", "NOT_REPORTED"),
                                level = item.optInt("level", -1),
                                maxCapacity = item.optInt("maxCapacity", -1)
                            )
                        )
                    }
                }
            },
            oidValues = buildList {
                if (oidValues != null) {
                    for (i in 0 until oidValues.length()) {
                        val item = oidValues.optJSONObject(i) ?: continue
                        add(
                            SnmpOidValue(
                                oid = item.optString("oid"),
                                value = item.optString("value"),
                                valueType = item.optString("valueType"),
                                reported = item.optBoolean("reported", false)
                            )
                        )
                    }
                }
            },
            diagnostics = obj.optJSONArray("diagnostics").jsonStringList(),
            error = obj.optString("error")
        )
    }

    private fun parseMergedCapabilityStatus(rawJson: String, traceId: String): MergedCapabilityStatus {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        if (obj == null) {
            return MergedCapabilityStatus(
                ok = false,
                classification = "Unknown",
                reason = "Rust merged capability/status payload is malformed.",
                traceRequestId = traceId,
                onlineTruth = "NOT_REPORTED",
                reachabilityTruth = "NOT_REPORTED",
                consumablesTruth = "NOT_REPORTED",
                trayTruth = "NOT_REPORTED",
                paperTruth = "NOT_REPORTED",
                errorTruth = "NOT_REPORTED",
                capabilityTruth = "NOT_REPORTED",
                capabilities = CapabilityModel(
                    copiesSupported = "NOT_REPORTED",
                    paperSizes = emptyList(),
                    trays = emptyList(),
                    duplexModes = emptyList(),
                    colorModes = emptyList(),
                    qualityModes = emptyList(),
                    mediaTypes = emptyList(),
                    capabilityTruth = "NOT_REPORTED"
                ),
                trays = emptyList(),
                consumables = emptyList(),
                errors = emptyList(),
                recommendations = emptyList(),
                diagnostics = listOf("Malformed JSON")
            )
        }

        val capabilitiesObj = obj.optJSONObject("capabilities") ?: JSONObject()
        val capabilities = CapabilityModel(
            copiesSupported = capabilitiesObj.optString("copiesSupported", "NOT_REPORTED"),
            paperSizes = capabilitiesObj.optJSONArray("paperSizes").jsonStringList(),
            trays = capabilitiesObj.optJSONArray("trays").jsonStringList(),
            duplexModes = capabilitiesObj.optJSONArray("duplexModes").jsonStringList(),
            colorModes = capabilitiesObj.optJSONArray("colorModes").jsonStringList(),
            qualityModes = capabilitiesObj.optJSONArray("qualityModes").jsonStringList(),
            mediaTypes = capabilitiesObj.optJSONArray("mediaTypes").jsonStringList(),
            finishingOptions = capabilitiesObj.optJSONArray("finishingOptions").jsonStringList(),
            capabilityTruth = capabilitiesObj.optString("capabilityTruth", obj.optString("capabilityTruth", "NOT_REPORTED")),
            // Spec 8.30: carried through exactly as the Rust merge received it. A printer that
            // reported no default leaves these empty, which the app reads as NOT_REPORTED.
            mediaDefault = capabilitiesObj.optString("mediaDefault").trim(),
            mediaColDefault = capabilitiesObj.optString("mediaColDefault").trim()
        )

        val trays = buildList {
            val arr = obj.optJSONArray("trays") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                add(
                    MergedTray(
                        source = item.optString("source"),
                        state = item.optString("state", "NOT_REPORTED"),
                        levelPercent = item.optInt("levelPercent", -1),
                        sourceProtocol = item.optString("sourceProtocol"),
                        mediaName = item.optString("mediaName").trim(),
                        mediaType = item.optString("mediaType").trim()
                    )
                )
            }
        }

        val consumables = buildList {
            val arr = obj.optJSONArray("consumables") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                add(
                    MergedConsumable(
                        name = item.optString("name"),
                        state = item.optString("state", "NOT_REPORTED"),
                        levelPercent = item.optInt("levelPercent", -1),
                        sourceProtocol = item.optString("sourceProtocol")
                    )
                )
            }
        }

        return MergedCapabilityStatus(
            ok = obj.optBoolean("ok", false),
            classification = obj.optString("classification", "Unknown"),
            reason = obj.optString("reason"),
            traceRequestId = obj.optString("traceRequestId", traceId),
            onlineTruth = obj.optString("onlineTruth", "NOT_REPORTED"),
            reachabilityTruth = obj.optString("reachabilityTruth", "NOT_REPORTED"),
            consumablesTruth = obj.optString("consumablesTruth", "NOT_REPORTED"),
            trayTruth = obj.optString("trayTruth", "NOT_REPORTED"),
            paperTruth = obj.optString("paperTruth", "NOT_REPORTED"),
            errorTruth = obj.optString("errorTruth", "NOT_REPORTED"),
            capabilityTruth = obj.optString("capabilityTruth", capabilities.capabilityTruth),
            capabilities = capabilities,
            trays = trays,
            consumables = consumables,
            errors = obj.optJSONArray("errors").jsonStringList(),
            recommendations = obj.optJSONArray("recommendations").jsonStringList(),
            diagnostics = obj.optJSONArray("diagnostics").jsonStringList(),
            outputTrays = parseMergedOutputTrays(obj.optJSONArray("outputTrays"))
        )
    }

    private fun JSONArray?.jsonStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val value = optString(i).trim()
                if (value.isNotBlank()) add(value)
            }
        }
    }

    // ============================================================================
    // Discovery Engine Functions
    // ============================================================================

    data class NetworkHost(
        val ip: String,
        val hostname: String?,
        /**
         * 51.78: three answers. True a print port answered, false the host answered and no print
         * port is open, null nothing answered or the phone could not send - [reason] says which.
         * A Boolean here drew a host the phone never reached exactly like a host that said no.
         */
        val reachable: Boolean? = null,
        val responseTimeMs: Long = 0,
        /** Why [reachable] is null, or why it is false. Empty when a port answered. */
        val reason: String = ""
    )

    /**
     * 51.49: one port this request asked that produced no answer, and the state its connect
     * reached. The state is the engine's word ("refused", "timedOut", "unreachable",
     * "couldNotSend"); the sentence a person reads is built from it where the app words its own
     * strings, so nothing here is a Rust sentence with braces in it.
     */
    data class PortFailure(
        val port: Int,
        val state: String
    )

    data class PortProbeResult(
        val host: String,
        val port: Int,
        val open: Boolean,
        /**
         * 51.49: what the connect said, in the engine's five names - "open", "refused", "timedOut",
         * "unreachable", "couldNotSend". `open` keeps its old meaning; this is the field that says
         * why a port is not in it. Empty when the reply predates the field.
         */
        val state: String = "",
        val responseTimeMs: Long,
        val serviceHint: String?
    )

    data class ProtocolDetection(
        val protocol: String,
        val detected: Boolean,
        val port: Int,
        val confidence: Int,
        val reason: String = "",
        val endpointPath: String? = null
    )

    data class DetectedEndpoint(
        val protocol: String,
        val port: Int,
        val path: String,
        val confidence: Int
    )

    data class DiscoverySessionStart(
        val ok: Boolean,
        val sessionId: String,
        val hostsDiscovered: Int,
        val hosts: List<NetworkHost>,
        /** Spec 42.3/42.4: set when the engine refused to sweep (nothing was scanned), e.g.
         *  NETWORK_NEEDS_CONFIRMATION, NOTICE_NOT_ACKNOWLEDGED, PREFIX_NOT_PRIVATE,
         *  RANGE_INVERTED, RANGE_TOO_LARGE, HOST_OUT_OF_RANGE, UNKNOWN_NETWORK_KIND. */
        val refusalCode: String = "",
        /** The notice the user must have seen before a sweep (Arabic text from the engine). */
        val notice: String = "",
        /**
         * 51.57: the same notice named by a key, so the app can word it in the phone's language
         * instead of printing the engine's Arabic. Empty when the engine did not send one (an
         * engine older than the key), which reads as "word the text you were given" and never as a
         * notice the user did not see. Nothing on the screen changes yet: the Arabic sentence stays
         * until the Dart side translates the key.
         */
        val noticeKey: String = "",
        /** Spec 42.4/H9: true when the sweep's deadline stopped it before every host in range was
         *  checked. "Nothing is there" and "we stopped looking" must never read the same. */
        val truncated: Boolean = false,
        /** Hosts in the requested range. */
        val hostsInRange: Int = 0,
        /** Hosts the deadline stopped the sweep reaching. Non-zero only when [truncated]. */
        val hostsNotReached: Int = 0,
        /** The interface the probes were bound to, as the engine reported it. Empty when the sweep
         *  left by an unnamed interface, which [sweepNote] then says out loud. */
        val localAddress: String = "",
        /** The engine's sentence for a sweep whose result cannot be read as an ordinary one - for
         *  example one that left by an unnamed interface, so an empty host list does not mean the
         *  network is empty. Empty when there is nothing to say. */
        val sweepNote: String = ""
    )

    data class HostProbeResult(
        val ok: Boolean,
        val host: String,
        val openPorts: List<PortProbeResult>,
        val detectedProtocols: List<ProtocolDetection>,
        val classification: String = "Unknown",
        val confidenceScore: Int = 0,
        val isLikelyPrinter: Boolean = false,
        val whyClassified: List<String> = emptyList(),
        val rejectedReasons: List<String> = emptyList(),
        val detectedEndpoints: List<DetectedEndpoint> = emptyList(),
        /**
         * 51.49: how the probe was routed, in the engine's own vocabulary, decided once per
         * request: "bound", "unboundNoInterfaceOnSubnet" or "unboundNoInterfaces". Empty when the
         * reply carried no interface block, which reads as unknown and never as "bound".
         */
        val interfaceOutcome: String = "",
        val interfaceName: String = "",
        /**
         * The local address the probe's connections were bound to, or null when the route table
         * chose. A bound address is what makes "this probe left by that interface" a fact rather
         * than an inference from the port result.
         */
        val localAddress: String? = null,
        /**
         * 51.49: every port this request asked, with the state its connect reached, open or not.
         * [openPorts] stays the open ones for the readers written for it. Empty when the reply
         * predates the field.
         */
        val portStates: List<PortProbeResult> = emptyList(),
        /**
         * 51.49: every port that produced no answer, with its state. Empty when every port that was
         * asked answered - which is the usual case, and why the card draws this list only when it
         * has something to say.
         */
        val portFailures: List<PortFailure> = emptyList()
    )

    /**
     * Spec 42.3: the trust decision for the phone's current network, made by Rust. [confirmedNetworkIds] are
     * the ids the user has confirmed. A reply that is not ok is a failure, not an answer: this throws rather
     * than inventing a decision, because a made-up ALLOW would start a scan nobody approved.
     */
    data class NetworkTrustEvaluation(
        val evaluated: Boolean,
        val decision: String,
        val networkId: String,
        val readable: Boolean,
        val mayConnectAutomatically: Boolean,
        /** "private" | "untrusted" | "public", the label nativeStartDiscovery takes. */
        val sweepNetworkKind: String,
        val networkConfirmed: Boolean,
        /** 51.57: the notice KEY the UI words in its own language. Never a sentence. */
        val scanNoticeKey: String,
        val maxHosts: Int,
        val minProbeGapMs: Long
    )

    fun evaluateNetworkTrust(
        hasIpv4Lan: Boolean,
        localAddress: String,
        prefixLength: Int,
        gateway: String,
        confirmedNetworkIds: Set<String>
    ): NetworkTrustEvaluation {
        requireRuntimeActive()
        val request = JSONObject()
            .put("hasIpv4Lan", hasIpv4Lan)
            .put("localAddress", localAddress)
            .put("prefixLength", prefixLength)
            .put("gateway", gateway)
            .put("confirmedNetworkIds", JSONArray(confirmedNetworkIds.toList()))
            .toString()
        val reply = JSONObject(nativeEvaluateNetworkTrust(request))
        if (!reply.optBoolean("ok", false)) {
            throw IllegalStateException("Rust network trust evaluation failed: ${reply.optString("error")}")
        }
        return NetworkTrustEvaluation(
            evaluated = reply.optBoolean("evaluated", false),
            // Unknown reply values fail closed: anything but a clear ALLOW asks the user.
            decision = reply.optString("decision", "ASK_USER"),
            networkId = reply.optString("networkId", ""),
            readable = reply.optBoolean("readable", false),
            mayConnectAutomatically = reply.optBoolean("mayConnectAutomatically", false),
            sweepNetworkKind = reply.optString("sweepNetworkKind", "untrusted"),
            networkConfirmed = reply.optBoolean("networkConfirmed", false),
            scanNoticeKey = reply.optString("scanNoticeKey", ""),
            maxHosts = reply.optInt("maxHosts", 254),
            minProbeGapMs = reply.optLong("minProbeGapMs", 5)
        )
    }

    private external fun nativeEvaluateNetworkTrust(factsJson: String): String

    /**
     * The range the engine chose for one sweep (native/printer_core/src/discovery/subnet_choice.rs).
     * [source] is "override", "stored" or "derived". [sweepLeavesPartOfTheNetworkUnswept] is true when the
     * interface is not a /24, so the sweep covers one /24 of its network and the screen has to say so.
     */
    data class SubnetRange(
        val prefix: String,
        val startHost: Int,
        val endHost: Int,
        val source: String,
        val sweepLeavesPartOfTheNetworkUnswept: Boolean,
        val interfaceName: String,
        val interfaceAddress: String,
        val interfacePrefixLength: Int,
        /** The interface's network, address and mask together, e.g. "10.0.0.0/16". Blank for a user range. */
        val interfaceNetwork: String,
        /**
         * What kind of network the range came from: "wifi", "ethernet", "cellular", "vpn",
         * "tethered" or "unknown", as the engine labelled it. Blank for a range the user typed.
         * The screen reads this instead of guessing a kind from an interface name.
         */
        val transport: String = ""
    )

    /**
     * The engine's answer to "which range". A null [range] is a real answer ("there is no network to
     * sweep") and [noRangeReason] says which one: "noActiveInterfaceNamed",
     * "activeInterfaceHasNoSweepableAddress" or "activeInterfaceIsIpv6Only". [engineUnavailable] and [failure] are the states where the
     * question could not be asked at all; neither is ever reported as an empty network.
     */
    data class SubnetChoice(
        val range: SubnetRange?,
        /**
         * Every range this sweep should cover, the first one included in [range] as well so a caller
         * that reads one range keeps working. One entry per network the phone is on, plus a range the
         * user saved. Empty only when [range] is null.
         */
        val ranges: List<SubnetRange> = emptyList(),
        val noRangeReason: String = "",
        val noRangeInterface: String = "",
        val engineUnavailable: Boolean = false,
        val failure: String = ""
    )

    /**
     * A1: ask the engine which range this sweep covers. Kotlin enumerates the interfaces
     * ([com.mtolba.printerhubpro.network.NetworkInterfaceFacts]) and passes them with the stored value;
     * the decision, including "there is no range", is the engine's.
     */
    fun chooseSubnet(
        overridePrefix: String,
        storedPrefix: String,
        startHost: Int,
        endHost: Int,
        interfacesJson: String
    ): SubnetChoice {
        if (!isRuntimeLoaded()) {
            // Spec 42.4/C7: an engine that is not there is its own state, never "no network found".
            val missing = SubnetChoice(range = null, engineUnavailable = true)
            Log.i(SWEEP_TAG, describeSweepChoice(missing, overridePrefix, storedPrefix))
            return missing
        }
        val choice = runCatching {
            parseSubnetChoice(
                nativeChooseSubnet(overridePrefix, storedPrefix, startHost, endHost, interfacesJson)
            )
        }.getOrElse { error ->
            SubnetChoice(
                range = null,
                failure = error.message.orEmpty().ifBlank { "NATIVE_CALL_FAILED" }
            )
        }
        Log.i(SWEEP_TAG, describeSweepChoice(choice, overridePrefix, storedPrefix))
        return choice
    }

    /**
     * The sweep line: one sentence for every answer to "which range", logged here because this
     * function is the only place every answer passes through and because the engine cannot reach
     * logcat. It is logged before any host is probed, so a run that never sweeps still says why -
     * "no sweep line at all" has to mean "the question was never asked", never "it ran silently".
     *
     * The three settings states are named, because they are the whole subnet argument: an override
     * wins over a stored value, a stored value wins over the interfaces, and only then is a range
     * derived. A line that named the range without saying which of the three produced it would
     * leave the same question open.
     */
    internal fun describeSweepChoice(
        choice: SubnetChoice,
        overridePrefix: String,
        storedPrefix: String
    ): String {
        val settings = when {
            overridePrefix.isNotBlank() -> "override=" + overridePrefix
            storedPrefix.isNotBlank() -> "stored=" + storedPrefix
            else -> "no override, no stored value"
        }
        val range = choice.range
        return when {
            range != null ->
                "sweep: range=" + range.prefix + " hosts=" + range.startHost + "-" + range.endHost +
                    " source=" + range.source +
                    " interface=" + range.interfaceName + " " + range.interfaceAddress + "/" +
                    range.interfacePrefixLength +
                    (if (range.interfaceNetwork.isBlank()) "" else " network=" + range.interfaceNetwork) +
                    " narrowed=" + range.sweepLeavesPartOfTheNetworkUnswept +
                    " settings=" + settings
            choice.engineUnavailable ->
                "sweep: not run, the engine is not loaded; settings=" + settings
            choice.failure.isNotBlank() ->
                "sweep: not run, the engine refused (" + choice.failure + "); settings=" + settings
            else ->
                "sweep: not run, no usable range (" +
                    choice.noRangeReason.ifBlank { "unstated" } + ")" +
                    (if (choice.noRangeInterface.isBlank()) "" else " interface=" + choice.noRangeInterface) +
                    "; settings=" + settings
        }
    }

    /** The keys every range carries, and that the sweep sentence is built from. */
    private val REQUIRED_RANGE_KEYS = listOf("startHost", "endHost", "source", "sweepLeavesPartOfTheNetworkUnswept")

    internal fun parseSubnetChoice(raw: String): SubnetChoice {
        val json = JSONObject(raw)
        if (!json.optBoolean("ok", false)) {
            // The request itself could not be read (BAD_INTERFACE_JSON, HOST_OUT_OF_RANGE).
            return SubnetChoice(range = null, failure = json.optString("code", "ENGINE_REFUSED"))
        }
        // Every range the engine listed, in the order it listed them. An engine that predates
        // `ranges` answers with `range` alone, and that one range is the whole list.
        val listed = json.optJSONArray("ranges")
        val ranges = if (listed != null) {
            (0 until listed.length()).mapNotNull { index ->
                listed.optJSONObject(index)?.let(::parseSubnetRange)
            }
        } else {
            emptyList()
        }
        val rangeJson = json.optJSONObject("range")
        // optInt and optBoolean turn a renamed key into 0 and false, which is how a partial sweep
        // stops announcing itself while every test stays green. A range without them is unreadable,
        // not a clean sweep: the same rule parseScanPlan follows when it refuses a plan with no
        // `ok` flag. One emitter writes this payload today (range_payload in lib.rs, pinned by
        // the_range_reply_emits_exactly_the_keys_kotlin_reads), so this guards a future producer as
        // much as this one.
        //
        // This check reads the raw objects, before any of them is parsed, and it has to. parseSubnetRange
        // answers null for a range it cannot read and the mapNotNull above drops it, so a check placed
        // inside the parse would let a malformed range disappear and the reply still read clean.
        val rawRanges = mutableListOf<org.json.JSONObject>()
        for (index in 0 until (listed?.length() ?: 0)) {
            listed?.optJSONObject(index)?.let { rawRanges.add(it) }
        }
        rangeJson?.let { rawRanges.add(it) }
        if (rawRanges.any { obj -> REQUIRED_RANGE_KEYS.any { !obj.has(it) } }) {
            return SubnetChoice(range = null, failure = "RANGE_UNREADABLE")
        }
        if (rangeJson == null && ranges.isEmpty()) {
            return SubnetChoice(
                range = null,
                noRangeReason = json.optString("reason", "noActiveInterfaceNamed"),
                noRangeInterface = if (json.isNull("interface")) "" else json.optString("interface", "")
            )
        }
        val single = rangeJson?.let(::parseSubnetRange)
        val all = if (ranges.isNotEmpty()) ranges else listOfNotNull(single)
        val first = all.firstOrNull() ?: single
        if (first == null || first.prefix.isBlank()) {
            return SubnetChoice(range = null, failure = "EMPTY_PREFIX")
        }
        return SubnetChoice(range = first, ranges = all)
    }

    /** One range as the engine sent it, or null when it names no prefix. */
    private fun parseSubnetRange(rangeJson: org.json.JSONObject): SubnetRange? {
        val prefix = rangeJson.optString("prefix", "")
        if (prefix.isBlank()) return null
        val iface = rangeJson.optJSONObject("interface")
        return SubnetRange(
            prefix = prefix,
            startHost = rangeJson.optInt("startHost", 0),
            endHost = rangeJson.optInt("endHost", 0),
            source = rangeJson.optString("source", ""),
            sweepLeavesPartOfTheNetworkUnswept = rangeJson.optBoolean("sweepLeavesPartOfTheNetworkUnswept", false),
            interfaceName = iface?.optString("name", "").orEmpty(),
            interfaceAddress = iface?.optString("address", "").orEmpty(),
            interfacePrefixLength = iface?.optInt("prefixLen", 0) ?: 0,
            interfaceNetwork = if (rangeJson.isNull("interfaceNetwork")) {
                ""
            } else {
                rangeJson.optString("interfaceNetwork", "")
            },
            transport = iface?.optString("transport", "").orEmpty()
        )
    }

    /**
     * Doc 10 section 4, facts in and plan out: one JSON string each way.
     *
     * Three answers, different on purpose. [ScanPlan.available] false with ENTRY_MISSING is a
     * library that does not carry the entry point - an old Rust library with a new Kotlin half,
     * a real state during a rollout - and it must say so rather than crash or read as "no
     * printers". ok false with a reason is Rust answering that there is no range, which is an
     * answer. ok true is a plan.
     */
    fun scanPlan(factsJson: String): ScanPlan {
        if (!isRuntimeLoaded()) {
            return ScanPlan(available = false, ok = false, failure = "ENGINE_UNAVAILABLE")
        }
        return runCatching { parseScanPlan(nativeScanPlan(factsJson)) }
            .getOrElse { error -> planForFailure(error) }
    }

    /** The failure classifier, separate from the call so the missing-entry state can be tested. */
    internal fun planForFailure(error: Throwable): ScanPlan =
        if (error is UnsatisfiedLinkError || error is NoSuchMethodError) {
            // The entry point is not in this library build. Named, not swallowed.
            ScanPlan(available = false, ok = false, failure = "ENTRY_MISSING")
        } else {
            ScanPlan(
                available = true,
                ok = false,
                failure = error.message.orEmpty().ifBlank { "NATIVE_CALL_FAILED" }
            )
        }

    internal fun parseScanPlan(raw: String): ScanPlan {
        val json = JSONObject(raw)
        if (!json.has("ok")) {
            // A plan without the flag is not a plan for a network with no printers.
            return ScanPlan(available = true, ok = false, failure = "PLAN_UNREADABLE")
        }
        if (!json.optBoolean("ok", false)) {
            return ScanPlan(
                available = true,
                ok = false,
                reason = json.optString("reason", "PLAN_REFUSED"),
                note = json.optString("note", ""),
                timeoutMs = json.optInt("timeoutMs", 0)
            )
        }
        val channelsJson = json.optJSONArray("channels")
        val channels = if (channelsJson == null) {
            emptyList()
        } else {
            (0 until channelsJson.length())
                .map { channelsJson.optString(it, "") }
                .filter { it.isNotBlank() }
        }
        return ScanPlan(
            available = true,
            ok = true,
            prefix = json.optString("prefix", ""),
            startHost = json.optInt("startHost", 0),
            endHost = json.optInt("endHost", 0),
            timeoutMs = json.optInt("timeoutMs", 0),
            channels = channels,
            source = json.optString("source", ""),
            interfaceName = if (json.isNull("interface")) "" else json.optString("interface", ""),
            narrowed = json.optBoolean("narrowed", false),
            note = json.optString("note", "")
        )
    }

    private external fun nativeScanPlan(factsJson: String): String

    private external fun nativeChooseSubnet(
        overridePrefix: String,
        storedPrefix: String,
        startHost: Int,
        endHost: Int,
        interfacesJson: String
    ): String

    fun startDiscovery(
        subnet: String,
        startHost: Int,
        endHost: Int,
        timeoutMs: Int,
        profile: String = "balanced",
        /** "private", "public" or "untrusted". The default is refused by the engine on purpose. */
        networkKind: String = "unknown",
        /** The user confirmed sweeping a public/untrusted network. Not needed for "private". */
        networkConfirmed: Boolean = false,
        /** The user was shown the scan notice. Required for every sweep. */
        noticeAcknowledged: Boolean = false,
        /**
         * The interface address the probes must leave by - the address of the interface the range
         * was chosen for. Required, not defaulted: a default would keep every caller compiling by
         * silently unbinding the sweep, and a sweep that left by the route table cannot say which
         * network it looked at.
         */
        localAddress: String
    ): DiscoverySessionStart {
        if (!isRuntimeLoaded()) {
            // Spec 42.4/C7: an engine that is not there is its own state, never "nothing found on the network".
            return DiscoverySessionStart(
                ok = false,
                sessionId = "",
                hostsDiscovered = 0,
                hosts = emptyList(),
                refusalCode = "ENGINE_UNAVAILABLE"
            )
        }

        return runCatching {
            val result = nativeStartDiscovery(
                subnet, startHost, endHost, timeoutMs, profile,
                networkKind, networkConfirmed, noticeAcknowledged, localAddress
            )
            val json = JSONObject(result)
            val hosts = mutableListOf<NetworkHost>()

            if (json.optBoolean("ok", false)) {
                json.optJSONArray("hosts")?.let {
                    for (i in 0 until it.length()) {
                        val h = it.getJSONObject(i)
                        hosts.add(
                            NetworkHost(
                                ip = h.optString("ip", ""),
                                hostname = h.optString("hostname", "").ifBlank { null },
                                reachable = if (h.has("reachable") && !h.isNull("reachable")) {
                                    h.optBoolean("reachable")
                                } else {
                                    null
                                },
                                reason = h.optString("reason", ""),
                                responseTimeMs = h.optLong("responseTimeMs", 0)
                            )
                        )
                    }
                }
            }

            DiscoverySessionStart(
                ok = json.optBoolean("ok", false),
                sessionId = json.optString("sessionId", ""),
                hostsDiscovered = json.optInt("hostsDiscovered", 0),
                hosts = hosts,
                refusalCode = if (json.optBoolean("refused", false)) json.optString("code", "") else "",
                notice = json.optString("notice", ""),
                noticeKey = json.optString("noticeKey", ""),
                truncated = json.optBoolean("truncated", false),
                hostsInRange = json.optInt("hostsInRange", 0),
                hostsNotReached = json.optInt("hostsNotReached", 0),
                localAddress = json.optString("localAddress", ""),
                sweepNote = json.optString("sweepNote", "")
            )
        }.getOrElse {
            DiscoverySessionStart(
                ok = false,
                sessionId = "",
                hostsDiscovered = 0,
                hosts = emptyList(),
                refusalCode = "SWEEP_FAILED"
            )
        }
    }

    /**
     * [interfacesJson] is the platform's interface list in the wire shape `chooseSubnet` already
     * takes. The engine decides which interface this probe leaves by, and says in its reply which
     * of the three outcomes it reached. An empty string means the caller had no list, which is
     * "we could not tell" rather than "no interface matches".
     */
    fun probeHost(
        host: String,
        profile: String = "balanced",
        timeoutMs: Int = 350,
        interfacesJson: String = ""
    ): HostProbeResult {
        if (!isRuntimeLoaded()) {
            return HostProbeResult(
                ok = false,
                host = host,
                openPorts = emptyList(),
                detectedProtocols = emptyList(),
                classification = "Unknown",
                confidenceScore = 0,
                isLikelyPrinter = false,
                whyClassified = listOf("Rust runtime is not loaded."),
                rejectedReasons = emptyList(),
                detectedEndpoints = emptyList()
            )
        }

        return runCatching {
            val result = nativeProbeHost(host, profile, timeoutMs, interfacesJson)
            val json = JSONObject(result)
            val ports = mutableListOf<PortProbeResult>()
            val protocols = mutableListOf<ProtocolDetection>()
            val endpoints = mutableListOf<DetectedEndpoint>()

            if (json.optBoolean("ok", false)) {
                json.optJSONArray("openPorts")?.let {
                    for (i in 0 until it.length()) {
                        val p = it.getJSONObject(i)
                        ports.add(
                            PortProbeResult(
                                host = p.optString("host", host),
                                port = p.optInt("port", 0),
                                open = p.optBoolean("open", false),
                                state = p.optString("state", ""),
                                responseTimeMs = p.optLong("responseTimeMs", 0),
                                serviceHint = p.optString("serviceHint", "").ifBlank { null }
                            )
                        )
                    }
                }

                json.optJSONArray("detectedProtocols")?.let {
                    for (i in 0 until it.length()) {
                        val pr = it.getJSONObject(i)
                        protocols.add(
                            ProtocolDetection(
                                protocol = pr.optString("protocol", ""),
                                detected = pr.optBoolean("detected", false),
                                port = pr.optInt("port", 0),
                                confidence = pr.optInt("confidence", 0),
                                reason = pr.optString("reason", ""),
                                endpointPath = pr.optString("endpointPath", "").ifBlank { null }
                            )
                        )
                    }
                }

                json.optJSONArray("detectedEndpoints")?.let {
                    for (i in 0 until it.length()) {
                        val ep = it.getJSONObject(i)
                        endpoints.add(
                            DetectedEndpoint(
                                protocol = ep.optString("protocol", ""),
                                port = ep.optInt("port", 0),
                                path = ep.optString("path", "/").ifBlank { "/" },
                                confidence = ep.optInt("confidence", 0)
                            )
                        )
                    }
                }
            }

            // 51.49: every port asked, with its state. Read beside openPorts rather than instead of
            // it: a refused port and an unreachable host are different answers and both are absent
            // from openPorts, which is why the two used to be indistinguishable.
            val portStates = mutableListOf<PortProbeResult>()
            // The reply's key is `portFailures`, the same name this result carries to the screen.
            // It is not `probeErrors`: this response already has a `probeErrors` of its own, a list
            // of strings for the probe itself failing to run, and one word for two facts is the
            // confusion the row exists to remove.
            val portFailures = mutableListOf<PortFailure>()
            json.optJSONArray("portFailures")?.let {
                for (i in 0 until it.length()) {
                    val p = it.getJSONObject(i)
                    portFailures.add(
                        PortFailure(port = p.optInt("port", 0), state = p.optString("state", ""))
                    )
                }
            }
            json.optJSONArray("portStates")?.let {
                for (i in 0 until it.length()) {
                    val p = it.getJSONObject(i)
                    portStates.add(
                        PortProbeResult(
                            host = host,
                            port = p.optInt("port", 0),
                            open = p.optBoolean("open", false),
                            state = p.optString("state", ""),
                            responseTimeMs = p.optLong("responseTimeMs", 0),
                            serviceHint = p.optString("serviceHint", "").ifBlank { null }
                        )
                    )
                }
            }
            // 51.49: the engine names the interface this probe left by and says which of the two
            // reasons it did not. Read here, because a field the bridge drops is a field nobody
            // can act on; the three empty defaults keep a reply without the block honest.
            val interfaceJson = json.optJSONObject("interface")
            HostProbeResult(
                ok = json.optBoolean("ok", false),
                host = host,
                openPorts = ports,
                detectedProtocols = protocols,
                classification = json.optString("classification", "Unknown"),
                confidenceScore = json.optInt("confidenceScore", 0),
                isLikelyPrinter = json.optBoolean("isLikelyPrinter", false),
                whyClassified = json.optJSONArray("whyClassified").jsonStringList(),
                rejectedReasons = json.optJSONArray("rejectedReasons").jsonStringList(),
                detectedEndpoints = endpoints,
                interfaceOutcome = interfaceJson?.optString("outcome").orEmpty(),
                interfaceName = interfaceJson?.optString("name").orEmpty(),
                localAddress = interfaceJson?.optString("localAddress").orEmpty().ifBlank { null },
                portStates = portStates,
                portFailures = portFailures
            )
        }.getOrElse {
            HostProbeResult(
                ok = false,
                host = host,
                openPorts = emptyList(),
                detectedProtocols = emptyList(),
                classification = "Unknown",
                confidenceScore = 0,
                isLikelyPrinter = false,
                whyClassified = listOf("Probe parsing failed: ${it.message}"),
                rejectedReasons = emptyList(),
                detectedEndpoints = emptyList()
            )
        }
    }

    // Native discovery functions
    fun queryCapabilities(printerJson: String): String {
        return try {
            nativeQueryCapabilities(printerJson)
        } catch (e: Exception) {
            Log.e(tag, "Error querying capabilities: ${e.message}")
            """{"ok":false,"error":"${e.message}"}"""
        }
    }

    private external fun nativeQueryCapabilities(
        printerJson: String
    ): String

    /**
     * E25: the printer's own firmware version from a nativeQueryCapabilities reply (top-level "firmwareVersion").
     * Null when the key is absent, JSON null, blank, or the reply is not a JSON object: unknown, never "" or a guess.
     * Pass the result to analyzeIdentity(..., firmwareVersion).
     */
    internal fun firmwareVersionOf(queryCapabilitiesJson: String): String? {
        val o = runCatching { JSONObject(queryCapabilitiesJson) }.getOrNull() ?: return null
        if (!o.has("firmwareVersion") || o.isNull("firmwareVersion")) return null
        return (o.opt("firmwareVersion") as? String)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private external fun nativeStartDiscovery(
        subnet: String,
        startHost: Int,
        endHost: Int,
        timeoutMs: Int,
        profile: String,
        networkKind: String,
        networkConfirmed: Boolean,
        noticeAcknowledged: Boolean,
        localAddress: String
    ): String

    private external fun nativeProbeHost(
        host: String,
        profile: String,
        timeoutMs: Int,
        interfacesJson: String
    ): String

    // ---------------------------------------------------------------------------------
    // SSDP. The socket, the M-SEARCH, the response parsing, the description read, the
    // printer filter and the dedupe are the engine's (discovery::ssdp). Kotlin holds the
    // Android multicast lock and maps what the engine found into a device record.
    // ---------------------------------------------------------------------------------

    /** One SSDP answer as the engine read it. [deviceType] is the UPnP device type (§51.11). */
    data class SsdpAnnouncement(
        val host: String = "",
        val location: String = "",
        val server: String = "",
        val searchTarget: String = "",
        val uniqueServiceName: String = "",
        val deviceType: String = ""
    )

    /** Manufacturer and model name from a UPnP description. Both empty when it was not read. */
    data class SsdpIdentity(val manufacturer: String = "", val modelName: String = "")

    /** One SSDP device with the description the engine read for it, before it becomes a record. */
    data class SsdpDescriptionDevice(
        val host: String = "",
        val location: String = "",
        val server: String = "",
        val searchTarget: String = "",
        val uniqueServiceName: String = "",
        val friendlyName: String = "",
        val manufacturer: String = "",
        val modelName: String = "",
        val deviceType: String = ""
    )

    /**
     * D6: ONE M-SEARCH for the whole scan, answered as a list. The engine owns the socket and
     * dedupes by host, so a caller cannot accidentally turn this into one search per host.
     * An empty list is a normal answer on a network that refuses multicast, and an engine that
     * is not loaded, or a search that failed, throws [DiscoveryChannelUnavailable] so the caller can say
     * so; it never reads as "no printers answered".
     */
    fun ssdpSearch(timeoutMs: Int, interfaceAddress: String, limit: Int = 8): List<SsdpAnnouncement> {
        requireEngine("SSDP")
        // An engine call that FAILED is a search that did not run, not a network where nobody
        // answered; an empty list from a normal search stays a normal answer.
        return runCatching { parseSsdpAnnouncements(nativeSsdpSearch(timeoutMs, limit, interfaceAddress)) }
            .getOrElse { error ->
                throw DiscoveryChannelUnavailable("SSDP discovery did not run: ${error.message ?: error.javaClass.simpleName}")
            }
    }

    internal fun parseSsdpAnnouncements(json: String): List<SsdpAnnouncement> {
        val array = JSONArray(json)
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            SsdpAnnouncement(
                host = item.optString("host", ""),
                location = item.optString("location", ""),
                server = item.optString("server", ""),
                searchTarget = item.optString("serviceType", ""),
                uniqueServiceName = item.optString("usn", ""),
                deviceType = item.optString("deviceType", "")
            )
        }
    }

    /** §51.11: the manufacturer and model name in the description at [location]. */
    fun ssdpIdentity(location: String): SsdpIdentity {
        if (location.isBlank() || !isRuntimeLoaded()) return SsdpIdentity()
        return runCatching {
            val json = JSONObject(nativeSsdpIdentity(location))
            SsdpIdentity(
                manufacturer = json.optString("manufacturer", ""),
                modelName = json.optString("modelName", "")
            )
        }.getOrDefault(SsdpIdentity())
    }

    /** The discovery pipeline's SSDP phase: both search targets, the description, the filter. */
    fun ssdpDiscover(timeoutMs: Int, interfaceAddress: String): List<SsdpDescriptionDevice> {
        if (!isRuntimeLoaded()) return emptyList()
        return runCatching { parseSsdpDevices(nativeSsdpDiscover(timeoutMs, interfaceAddress)) }
            .getOrDefault(emptyList())
    }

    internal fun parseSsdpDevices(json: String): List<SsdpDescriptionDevice> {
        val array = JSONArray(json)
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            SsdpDescriptionDevice(
                host = item.optString("host", ""),
                location = item.optString("location", ""),
                server = item.optString("server", ""),
                searchTarget = item.optString("searchTarget", ""),
                uniqueServiceName = item.optString("uniqueServiceName", ""),
                friendlyName = item.optString("friendlyName", ""),
                manufacturer = item.optString("manufacturer", ""),
                modelName = item.optString("modelName", ""),
                deviceType = item.optString("deviceType", "")
            )
        }
    }

    /**
     * Asks a running [ssdpDiscover] to stop. The engine checks the flag about every 50 ms, so
     * a stop returns promptly instead of after the search budget. Safe to call when nothing
     * is running or when the engine is not loaded.
     */
    fun ssdpCancel() {
        if (!isRuntimeLoaded()) return
        runCatching { nativeSsdpCancel() }
    }

    private external fun nativeSsdpCancel(): String

    private external fun nativeSsdpSearch(timeoutMs: Int, limit: Int, interfaceAddress: String): String

    private external fun nativeIppJobStateName(state: Int): String

    private external fun nativeIppErrorKeyword(failureText: String): String

    private external fun nativeIppSecurePrintCapabilities(attributesJson: String, holdUntil: String): String

    private external fun nativeIppLayoutCapabilities(attributesJson: String): String

    private external fun nativeSsdpIdentity(location: String): String

    private external fun nativeSsdpDiscover(timeoutMs: Int, interfaceAddress: String): String

    private external fun nativeIppJobAttributePlan(inputJson: String): String

    private external fun nativeIppCopiesDecision(requestedCopies: Int, copiesSupportedReported: Boolean, supportsRequestedCopies: Boolean): String

    private external fun nativeEffectivePageRange(hasPreparedFilteredDocument: Boolean, pageRangeText: String, payloadPageRange: String): String

    /**
     * A unicast SSDP search straight at one printer, answered with its LOCATION headers
     * (spec 5.1: the printer's own device description, for its icon). The socket and the
     * response parse are the engine's; an empty list means the printer did not answer, which
     * is not an error.
     */
    fun ssdpUnicastLocations(host: String, timeoutMs: Int, interfaceAddress: String): List<String> {
        if (host.isBlank() || !isRuntimeLoaded()) return emptyList()
        return runCatching { parseStringArray(nativeSsdpUnicastLocations(host, timeoutMs, interfaceAddress)) }
            .getOrDefault(emptyList())
    }

    internal fun parseStringArray(json: String): List<String> {
        val array = JSONArray(json)
        return (0 until array.length()).mapNotNull { index ->
            array.optString(index, "").takeIf { it.isNotBlank() }
        }
    }

    private external fun nativeSsdpUnicastLocations(host: String, timeoutMs: Int, interfaceAddress: String): String

    // ---------------------------------------------------------------------------------
    // mDNS. NsdManager (find and resolve) is Android's and stays in core/MdnsDiscovery.kt. The
    // plan, the dedupe, the resolve order, the merge and what a record says are the engine's
    // (discovery::mdns). Every call is a no-op or an empty answer when the engine is not loaded.
    // ---------------------------------------------------------------------------------

    /** How one mDNS run is laid out, as the engine decided it. */
    data class MdnsPlan(
        val budgetMs: Int = 0,
        val discoveryWindowMs: Int = 0,
        val resolveBudgetMs: Int = 0,
        val resolveAttemptMs: Int = 0,
        val serviceTypes: List<String> = emptyList()
    )

    /** One merged mDNS service with everything the engine concluded about it. */
    data class MdnsService(
        val serviceName: String = "",
        val hostAddress: String = "",
        val port: Int = 0,
        val serviceTypes: List<String> = emptyList(),
        val ipp: Boolean = false,
        val raw: Boolean = false,
        val lpd: Boolean = false,
        val web: Boolean = false,
        val printsDocuments: Boolean = false,
        val protocolGuess: String = "",
        val endpointPath: String = "",
        val txtRecords: String = "",
        val summary: String = "",
        val deviceKind: String = "",
        /**
         * The interface the answer arrived on, as the listener named it. Required for the same
         * reason as [MdnsServiceRecord.interfaceAddress]: the engine reports it, so nothing may
         * leave it to a default that would render as an answer.
         */
        val interfaceAddress: String
    )

    /** Throws [DiscoveryChannelUnavailable] when the engine is not loaded or gave no plan. */
    fun mdnsPlan(timeoutMs: Int): MdnsPlan {
        requireEngine("mDNS")
        return runCatching { parseMdnsPlan(nativeMdnsPlan(timeoutMs)) }.getOrNull()
            ?: throw DiscoveryChannelUnavailable("mDNS discovery did not run: the native engine gave no plan")
    }

    internal fun parseMdnsPlan(json: String): MdnsPlan {
        val item = JSONObject(json)
        val types = item.optJSONArray("serviceTypes")
        return MdnsPlan(
            budgetMs = item.optInt("budgetMs", 0),
            discoveryWindowMs = item.optInt("discoveryWindowMs", 0),
            resolveBudgetMs = item.optInt("resolveBudgetMs", 0),
            resolveAttemptMs = item.optInt("resolveAttemptMs", 0),
            serviceTypes = if (types == null) emptyList() else parseStringArray(types.toString())
        )
    }

    /**
     * Throws [DiscoveryChannelUnavailable] when the engine is not loaded. A channel that cannot
     * run says so; it does not return an empty list that reads as "no printers on this network".
     */
    internal fun requireEngine(channel: String) {
        if (!isRuntimeLoaded()) {
            throw DiscoveryChannelUnavailable("$channel discovery did not run: the native engine is not loaded")
        }
    }

    /** Same rule as [requireEngine], for a call that is not a discovery run. */
    private fun requireIppEngine(what: String) {
        if (!isRuntimeLoaded()) {
            throw DiscoveryChannelUnavailable("$what did not run: the native engine is not loaded")
        }
    }

    /**
     * RFC 8011 job-state name for a raw job-state value. Throws [DiscoveryChannelUnavailable]
     * when the engine is not loaded: a state nobody can name is not "unknown".
     */
    fun ippJobStateName(state: Int): String {
        requireIppEngine("IPP job-state")
        return nativeIppJobStateName(state)
    }

    /**
     * §6.3 / §6.13-6.20: the IPP job-template attribute plan, from the payload's raw fields.
     * Every keyword mapping and every attribute-check decision is the engine's; this call is
     * the marshalling seam. Throws [DiscoveryChannelUnavailable] when the engine is not loaded.
     */
    fun ippJobAttributePlan(inputJson: String): String {
        requireIppEngine("IPP job attribute plan")
        return nativeIppJobAttributePlan(inputJson)
    }

    /**
     * Copies ownership: the copies strategy for one IPP Print-Job, as JSON. The fallback rule is
     * the engine's. Throws [DiscoveryChannelUnavailable] when the engine is not loaded.
     */
    fun ippCopiesDecisionJson(
        requestedCopies: Int,
        copiesSupportedReported: Boolean,
        supportsRequestedCopies: Boolean
    ): String {
        requireIppEngine("IPP copies decision")
        return nativeIppCopiesDecision(requestedCopies, copiesSupportedReported, supportsRequestedCopies)
    }

    /**
     * Page-range ownership: "All" when a prepared document was already filtered to the selection,
     * so the attribute is never applied twice. Throws [DiscoveryChannelUnavailable] when the
     * engine is not loaded.
     */
    fun effectivePageRange(
        hasPreparedFilteredDocument: Boolean,
        pageRangeText: String,
        payloadPageRange: String
    ): String {
        requireIppEngine("IPP page range")
        return nativeEffectivePageRange(hasPreparedFilteredDocument, pageRangeText, payloadPageRange)
    }

    /**
     * §11.2: the IPP error keyword a failure text carries, or "" when there is none to be had.
     *
     * This used to throw [DiscoveryChannelUnavailable] when the engine was not loaded, on the reasoning that "no
     * error code" and "nobody could read the text" are different answers. They are - but this call is made while
     * a failure is being recorded, so throwing here replaced the caller's own answer with a discovery error: a
     * refusal became DiscoveryChannelUnavailable, and a real send failure became a sentence about the engine.
     * A classifier that cannot run must not take the failure path down with it, so an absent engine returns ""
     * and the caller keeps its fallback. "" means "no code known here"; it never means the printer reported no
     * error, and nothing downstream is allowed to read it that way ([com.mtolba.printerhubpro.repo.IppErrorCode]
     * answers null, which is "no code", not "no error").
     */
    fun ippErrorKeyword(failureText: String): String {
        if (!isRuntimeLoaded()) return ""
        return nativeIppErrorKeyword(failureText)
    }

    /** The attribute rows as the engine reads them: one [name, value] pair per row. */
    private fun attributeRowsJson(attributes: List<Pair<String, String>>): String {
        val rows = JSONArray()
        for ((name, value) in attributes) rows.put(JSONArray().put(name).put(value))
        return rows.toString()
    }

    /**
     * §43/§34.20: what the printer said about secure print. The rows go in, the engine's answer
     * comes back as JSON; every rule about the PIN limit, the tri-state support, the two hold
     * questions and the hold-until keywords is the engine's. Throws
     * [DiscoveryChannelUnavailable] when the engine is not loaded.
     */
    fun ippSecurePrintCapabilities(attributes: List<Pair<String, String>>, holdUntil: String): String {
        requireIppEngine("IPP secure-print capabilities")
        return nativeIppSecurePrintCapabilities(attributeRowsJson(attributes), holdUntil)
    }

    /**
     * §6.20-6.26: the layout facts the app may offer, from the rows the engine already returned.
     * Borderless is part of the answer by the engine's own rule. Throws
     * [DiscoveryChannelUnavailable] when the engine is not loaded.
     */
    fun ippLayoutCapabilities(attributes: List<Pair<String, String>>): String {
        requireIppEngine("IPP layout capabilities")
        return nativeIppLayoutCapabilities(attributeRowsJson(attributes))
    }

    /**
     * Starts a run and returns its id. Throws [DiscoveryChannelUnavailable] when the engine is
     * not loaded or when another mDNS run is still in flight (overlapping runs are refused, not
     * merged). Every other mdns call carries this id and [mdnsEnd] frees it.
     */
    fun mdnsBegin(): Long {
        requireEngine("mDNS")
        val id = runCatching { nativeMdnsBegin().trim().toLong() }.getOrDefault(0L)
        if (id <= 0L) {
            throw DiscoveryChannelUnavailable("mDNS discovery did not run: another mDNS discovery is still running")
        }
        return id
    }

    /** Frees the run. Safe to call after [mdnsFinish], twice, or with a stale id. */
    fun mdnsEnd(runId: Long) {
        if (!isRuntimeLoaded()) return
        runCatching { nativeMdnsEnd(runId) }
    }

    /** The index of a new announcement, or -1 when it was already announced (or on failure). */
    fun mdnsOffer(runId: Long, serviceName: String, serviceType: String): Int {
        if (!isRuntimeLoaded()) return -1
        return runCatching { nativeMdnsOffer(runId, serviceName, serviceType).trim().toInt() }.getOrDefault(-1)
    }

    fun mdnsFoundCount(runId: Long): Int {
        if (!isRuntimeLoaded()) return 0
        return runCatching { nativeMdnsFoundCount(runId).trim().toInt() }.getOrDefault(0)
    }

    /** The next announcement index to resolve, in found order, or -1 when none is waiting. */
    fun mdnsNextToResolve(runId: Long): Int {
        if (!isRuntimeLoaded()) return -1
        return runCatching { nativeMdnsNextToResolve(runId).trim().toInt() }.getOrDefault(-1)
    }

    /**
     * Hands the engine one resolved service. [txt] keeps the platform's attribute order.
     * [interfaceAddress] is the address of the interface the answer arrived on: a phone on two
     * networks hears the same printer twice, and the record has to say where it was heard.
     */
    fun mdnsResolved(runId: Long, serviceName: String, serviceType: String, hostAddress: String, port: Int, txt: List<Pair<String, String>>, interfaceAddress: String) {
        if (!isRuntimeLoaded()) return
        runCatching { nativeMdnsResolved(runId, mdnsResolvedJson(serviceName, serviceType, hostAddress, port, txt, interfaceAddress)) }
    }

    internal fun mdnsResolvedJson(serviceName: String, serviceType: String, hostAddress: String, port: Int, txt: List<Pair<String, String>>, interfaceAddress: String): String {
        val pairs = JSONArray()
        txt.forEach { (key, value) -> pairs.put(JSONArray().put(key).put(value)) }
        return JSONObject()
            .put("serviceName", serviceName)
            .put("serviceType", serviceType)
            .put("hostAddress", hostAddress)
            .put("port", port)
            .put("txt", pairs)
            .put("interfaceAddress", interfaceAddress)
            .toString()
    }

    /** Ends the run: the merged services that have a host. */
    fun mdnsFinish(runId: Long): List<MdnsService> {
        if (!isRuntimeLoaded()) return emptyList()
        return runCatching { parseMdnsServices(nativeMdnsFinish(runId)) }.getOrDefault(emptyList())
    }

    internal fun parseMdnsServices(json: String): List<MdnsService> {
        val array = JSONArray(json)
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            MdnsService(
                serviceName = item.optString("serviceName", ""),
                hostAddress = item.optString("hostAddress", ""),
                port = item.optInt("port", 0),
                serviceTypes = item.optJSONArray("serviceTypes")?.let { parseStringArray(it.toString()) }.orEmpty(),
                ipp = item.optBoolean("ipp", false),
                raw = item.optBoolean("raw", false),
                lpd = item.optBoolean("lpd", false),
                web = item.optBoolean("web", false),
                printsDocuments = item.optBoolean("printsDocuments", false),
                protocolGuess = item.optString("protocolGuess", ""),
                endpointPath = item.optString("endpointPath", ""),
                txtRecords = item.optString("txtRecords", ""),
                summary = item.optString("summary", ""),
                deviceKind = item.optString("deviceKind", ""),
                interfaceAddress = item.optString("interfaceAddress", "")
            )
        }
    }


    // ------------------------------------------------------------------
    // Spec §51: the classification decisions. Every rule - the weights, the
    // two thresholds, the contradiction penalty, the single-layer cap, the
    // band, the listing, the user's correction and the stored shapes - is
    // answered by the engine. These functions hand over what was observed
    // and read back what the engine decided.
    //
    // A call that cannot run throws [DiscoveryChannelUnavailable]. There is
    // no Kotlin fallback: a classification that did not run must never read
    // as "nothing was observed".
    // ------------------------------------------------------------------

    private inline fun fingerprintCall(block: () -> String): String {
        requireEngine("classification")
        return runCatching(block).getOrElse { error ->
            throw DiscoveryChannelUnavailable(
                "classification did not run: ${error.message ?: error.javaClass.simpleName}"
            )
        }
    }

    private fun fingerprintAnswer(value: String, what: String): String {
        if (value.isEmpty()) {
            throw DiscoveryChannelUnavailable(
                "classification did not run: the engine answered nothing for $what"
            )
        }
        return value
    }

    /** Doc 12 step 3: opens the scan whose probe answers the classification may read. */
    fun fingerprintAnswersBegin(): Long =
        fingerprintCall { nativeFingerprintAnswersBegin() }.trim().toLong()

    /** Closes the scan and drops what it noted. */
    fun fingerprintAnswersEnd() {
        requireEngine("classification")
        runCatching { nativeFingerprintAnswersEnd() }
    }

    /** §51.5/§51.6/§51.9/§51.10: the signal set for one probe. */
    fun fingerprintSignalsFromProbe(requestJson: String): String =
        fingerprintAnswer(
            fingerprintCall { nativeFingerprintSignalsFromProbe(requestJson) },
            "signalsFromProbe"
        )

    /** §51.2/§51.13: the verdict for a signal set. */
    fun fingerprintEvaluate(signalsJson: String): String =
        fingerprintAnswer(
            fingerprintCall { nativeFingerprintEvaluate(signalsJson) },
            "evaluate"
        )

    /** §51.22: the verdict a stored row carries, or "null" when it carries none. */
    fun fingerprintStoredVerdict(stored: String): String =
        fingerprintCall { nativeFingerprintStoredVerdict(stored) }

    /** §51.14-§51.16: the band a stored row carries, or "". */
    fun fingerprintBandOf(stored: String): String =
        fingerprintCall { nativeFingerprintBandOf(stored) }

    /** §51.3/§51.22: the stored text in the shape the profiles already carry. */
    fun fingerprintEvidenceJson(verdictJson: String): String =
        fingerprintAnswer(
            fingerprintCall { nativeFingerprintEvidenceJson(verdictJson) },
            "evidenceJson"
        )

    /** §51.3/§51.22: the stored text with the format version named. */
    fun fingerprintStoredVerdictJson(verdictJson: String): String =
        fingerprintAnswer(
            fingerprintCall { nativeFingerprintStoredVerdictJson(verdictJson) },
            "storedVerdictJson"
        )

    /** 51.24: the user's correction applied to a verdict. */
    fun fingerprintApplyUserCorrection(
        verdictJson: String,
        kindLabel: String,
        correctedAtMs: Long
    ): String =
        fingerprintAnswer(
            fingerprintCall {
                nativeFingerprintApplyUserCorrection(verdictJson, kindLabel, correctedAtMs)
            },
            "applyUserCorrection"
        )

    /** 51.24: the band a kind label names, or "". */
    fun fingerprintCorrectionBand(kindLabel: String): String =
        fingerprintCall { nativeFingerprintCorrectionBand(kindLabel) }

    /** 51.24: the stored correction as "BAND|atMs", or "" when nothing usable was saved. */
    fun fingerprintStoredCorrection(kindLabel: String, correctedAtMs: Long): String =
        fingerprintCall { nativeFingerprintStoredCorrection(kindLabel, correctedAtMs) }

    /** 51.24: the card line for a correction, or "". */
    fun fingerprintCorrectionSummaryLine(
        kindLabel: String,
        correctedAtMs: Long,
        dateText: String
    ): String =
        fingerprintCall {
            nativeFingerprintCorrectionSummaryLine(kindLabel, correctedAtMs, dateText)
        }

    /** 51.24/§51.22: the card line for a corrected row. */
    fun fingerprintCorrectedSummaryLine(
        kindLabel: String,
        correctedAtMs: Long,
        dateText: String
    ): String =
        fingerprintCall {
            nativeFingerprintCorrectedSummaryLine(kindLabel, correctedAtMs, dateText)
        }

    /** §51.21: the band a row is shown with, or "". */
    fun fingerprintBandForRow(kindLabel: String, correctedAtMs: Long, stored: String): String =
        fingerprintCall { nativeFingerprintBandForRow(kindLabel, correctedAtMs, stored) }

    /** §51.29: whether and how a host appears in the device list. */
    fun fingerprintListingFor(verdictJson: String, hasSignOfLife: Boolean): String =
        fingerprintAnswer(
            fingerprintCall { nativeFingerprintListingFor(verdictJson, hasSignOfLife) },
            "listingFor"
        )

    /** §51.14: the label for a verdict's band. */
    fun fingerprintBandLabel(verdictJson: String): String =
        fingerprintCall { nativeFingerprintBandLabel(verdictJson) }

    /** §51.21: the one-line card summary. */
    fun fingerprintSummaryLine(verdictJson: String): String =
        fingerprintCall { nativeFingerprintSummaryLine(verdictJson) }

    /** §51.20: the stored text with this attempt's probe records appended. */
    fun fingerprintWithProbeRecords(stored: String, recordsJson: String): String =
        fingerprintCall { nativeFingerprintWithProbeRecords(stored, recordsJson) }

    /** §51.3: a stored row whose read times are carried forward from the previous one. */
    fun fingerprintCarryForwardJson(previous: String, fresh: String): String =
        fingerprintCall { nativeFingerprintCarryForwardJson(previous, fresh) }

    /** §51.22: the "why did this show up" list. */
    fun fingerprintExplainClassification(verdictJson: String): String =
        fingerprintAnswer(
            fingerprintCall { nativeFingerprintExplainClassification(verdictJson) },
            "explainClassification"
        )

    /** §51.15: the stored text after an active verification. */
    fun fingerprintApplyVerification(stored: String, answerJson: String, observedAtMs: Long): String =
        fingerprintCall { nativeFingerprintApplyVerification(stored, answerJson, observedAtMs) }

    /** §51.15/§51.3: the stored text after a scan, keeping an earlier verification. */
    fun fingerprintMergeScanKeepingVerification(previous: String, fresh: String): String =
        fingerprintCall { nativeFingerprintMergeScanKeepingVerification(previous, fresh) }

    private external fun nativeFingerprintAnswersBegin(): String

    private external fun nativeFingerprintAnswersEnd()

    private external fun nativeFingerprintSignalsFromProbe(requestJson: String): String

    private external fun nativeFingerprintEvaluate(signalsJson: String): String

    private external fun nativeFingerprintStoredVerdict(stored: String): String

    private external fun nativeFingerprintBandOf(stored: String): String

    private external fun nativeFingerprintEvidenceJson(verdictJson: String): String

    private external fun nativeFingerprintStoredVerdictJson(verdictJson: String): String

    private external fun nativeFingerprintApplyUserCorrection(
        verdictJson: String,
        kindLabel: String,
        correctedAtMs: Long
    ): String

    private external fun nativeFingerprintCorrectionBand(kindLabel: String): String

    private external fun nativeFingerprintStoredCorrection(
        kindLabel: String,
        correctedAtMs: Long
    ): String

    private external fun nativeFingerprintCorrectionSummaryLine(
        kindLabel: String,
        correctedAtMs: Long,
        dateText: String
    ): String

    private external fun nativeFingerprintCorrectedSummaryLine(
        kindLabel: String,
        correctedAtMs: Long,
        dateText: String
    ): String

    private external fun nativeFingerprintBandForRow(
        kindLabel: String,
        correctedAtMs: Long,
        stored: String
    ): String

    private external fun nativeFingerprintListingFor(
        verdictJson: String,
        hasSignOfLife: Boolean
    ): String

    private external fun nativeFingerprintBandLabel(verdictJson: String): String

    private external fun nativeFingerprintSummaryLine(verdictJson: String): String

    private external fun nativeFingerprintWithProbeRecords(stored: String, recordsJson: String): String

    private external fun nativeFingerprintCarryForwardJson(previous: String, fresh: String): String

    private external fun nativeFingerprintExplainClassification(verdictJson: String): String

    private external fun nativeFingerprintApplyVerification(
        stored: String,
        answerJson: String,
        observedAtMs: Long
    ): String

    private external fun nativeFingerprintMergeScanKeepingVerification(
        previous: String,
        fresh: String
    ): String

    private external fun nativeMdnsPlan(timeoutMs: Int): String

    private external fun nativeMdnsBegin(): String

    private external fun nativeMdnsEnd(runId: Long): String

    private external fun nativeMdnsOffer(runId: Long, serviceName: String, serviceType: String): String

    private external fun nativeMdnsFoundCount(runId: Long): String

    private external fun nativeMdnsNextToResolve(runId: Long): String

    private external fun nativeMdnsResolved(runId: Long, serviceJson: String): String

    private external fun nativeMdnsFinish(runId: Long): String
}

/**
 * A discovery channel that could not run (engine not loaded, or an overlapping run refused).
 * Thrown on purpose and never turned into an empty list: the discovery chain's `safeDiscover`
 * turns it into a visible "discovery notice" row for the channel, so the user sees that the
 * channel did not run instead of reading an empty list as a fact about the network.
 */
class DiscoveryChannelUnavailable(message: String) : IllegalStateException(message)
