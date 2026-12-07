package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONArray
import org.json.JSONObject

/**
 * SINGLE-OWNER matrix for copies and page range, encoded as the decisions the
 * production pipeline actually takes. Every transport path applies copies exactly
 * once and applies the page range exactly once — the helpers below are the only
 * places that decide who that owner is.
 *
 * | Path                        | Copies owner                  | Page-range owner                  |
 * |-----------------------------|-------------------------------|-----------------------------------|
 * | IPP (Rust Print-Job)        | IPP "copies" job attribute    | pre-filtered PDF, else IPP        |
 * |                             | (+ per-copy fallback only on  | "page-ranges" attribute — never   |
 * |                             | demonstrable non-support)     | both (see [effectivePageRange])   |
 * | RAW 9100 (PJL/PCL framing)  | framing repetition with       | pre-filtered PDF only             |
 * |                             | @PJL SET COPIES=1 inside      | (RAW has no range attribute)      |
 * | LPD                         | one LPD job per copy          | pre-filtered PDF only             |
 * | USB / BT (SPP)              | framing repetition with       | pre-filtered PDF only             |
 * |                             | @PJL SET COPIES=1 inside      |                                   |
 * | Android framework dialog    | framework spooler (plan       | TolbaPrintDocumentAdapter onWrite |
 * | (ANDROID_FRAMEWORK)         | payload.copies normalized 1)  | PageRange[] (payload range is     |
 * |                             |                               | never re-applied)                 |
 * | Android PrintService        | TolbaPrint transport          | framework spool PDF is already    |
 * | (ANDROID_PRINT_SERVICE)     | (IPP attribute / framing)     | laid out; plan carries "All"      |
 *
 * COLLATION SEMANTICS (P-4):
 * - RAW 9100 / USB / BT (framing transports): copies are emitted as N separate,
 *   self-contained framed segments per job (prefix + payload + suffix repeated
 *   per copy — see PrinterNetworkTools.frameRawJobPayload). Copy 1 therefore
 *   finishes completely before copy 2 starts REGARDLESS of printer-side collate
 *   support: output is collated BY CONSTRUCTION, never dependent on a printer
 *   collate feature. Each segment declares @PJL SET COPIES=1 so the printer
 *   never multiplies the count a second time.
 * - IPP: the single `copies` job attribute delegates the count — and therefore
 *   collation — to the printer, which is correct per IPP (RFC 8011); the engine
 *   never splits into per-copy jobs unless the endpoint demonstrably reported
 *   it cannot honor the requested count (ippCopiesDecision fallback).
 */

/** Who applies the copy count for a given transport path. */
enum class CopiesOwnership {
    /** IPP Print-Job carries a single `copies` job attribute (Rust encodes it once). */
    IPP_COPIES_ATTRIBUTE,

    /** RAW 9100: payload framed N times, each frame opens with @PJL SET COPIES=1. */
    RAW_FRAMING_REPEAT,

    /** One LPD job per copy (repo-level loop). */
    LPD_JOB_REPEAT,

    /** USB host: payload framed N times with @PJL SET COPIES=1 per frame. */
    USB_FRAMING_REPEAT,

    /** Bluetooth SPP: payload framed N times with @PJL SET COPIES=1 per frame. */
    BLUETOOTH_FRAMING_REPEAT,

    /** Android print framework dialog owns copies; the plan payload is normalized to 1. */
    FRAMEWORK_SPOOLER,

    /** Path cannot print (no transport). */
    NONE
}

/** Who applies the page selection for a given transport path. */
enum class PageRangeOwnership {
    /** The document bytes are materialized with only the selected pages. */
    PRE_FILTERED_PDF,

    /** IPP `page-ranges` attribute on the unfiltered document. */
    IPP_PAGE_RANGES_ATTRIBUTE,

    /** Android framework PrintDocumentAdapter.onWrite(PageRange[]) filtering. */
    FRAMEWORK_ADAPTER,

    /** No range owner: the whole document is sent. */
    NONE
}

/**
 * The exact IPP job-template attributes a Print-Job carries. `pageRange` blank or
 * "All" means NO page-ranges attribute is encoded (the Rust bridge skips it for
 * blank/"All" tokens), which is what keeps pre-filtered documents single-owner.
 * `orientation` blank = printer default (no orientation-requested enum encoded);
 * `mediaType` blank = printer default (no media-type keyword encoded).
 */
data class IppJobAttributePlan(
    val copies: Int,
    val pageRange: String,
    val media: String,
    val mediaSource: String,
    val sides: String,
    val printColorMode: String,
    val printQuality: Int,
    val printScaling: String,
    val marginsPreset: String,
    val orientation: String = "",
    val mediaType: String = "",
    /**
     * What the plan had to substitute for print-scaling, when the printer did not report the mode
     * the user chose. Empty means nothing was substituted. Travels with the plan so the
     * substitution can be recorded on the job instead of happening silently.
     */
    val scalingNote: String = "",
    /**
     * One entry per attribute this plan was about to send, saying whether the printer reported the
     * keyword it carries. Empty only when the plan was built without a report at all.
     */
    val attributeChecks: List<AttributeCheck> = emptyList()
)

/** What the printer reported about one attribute, in the device's own words. Empty is silence. */
data class ReportedPrintKeywords(
    val mediaSizes: Set<String> = emptySet(),
    val mediaSources: Set<String> = emptySet(),
    val sides: Set<String> = emptySet(),
    val colorModes: Set<String> = emptySet(),
    val qualities: Set<String> = emptySet(),
    val mediaTypes: Set<String> = emptySet()
)

/** Whether the keyword the plan carries is one the printer actually reported. */
enum class AttributeCheckStatus {
    /** The printer reported this keyword for this attribute. */
    MATCHED,

    /** The printer reported nothing for this attribute: nothing is claimed either way, and the keyword is sent as before. */
    SILENCE,

    /** The printer reported a list for this attribute and this keyword is not in it: no attribute is sent. */
    NOT_IN_REPORT,

    /** Nothing was chosen, so nothing is sent. */
    NOT_CHOSEN,

    /** The engine stores no list for this attribute, so the keyword cannot be checked at all. */
    NOT_CHECKABLE
}

data class AttributeCheck(
    val field: String,
    val keyword: String,
    val status: AttributeCheckStatus
)

// The attribute-check rule (SILENCE / MATCHED / NOT_IN_REPORT / NOT_CHOSEN, and NOT_CHECKABLE
// for orientation) is the engine's now: resolve_plan_keyword in native/printer_core/src/ipp.rs,
// pinned by the plan tests there. It is not duplicated here.

// The 1..999 clamp is the engine's now (ipp::attribute_copies), used by the attribute plan and by
// the copies decision. There is no second copy of it here.

// P-2/P-3 integration complete: buildIppJobAttributePlan emits plan.orientation /
// plan.mediaType, and PrinterRepository.PrintPayload.toIppJobOptions copies both
// into RustNetBridge.IppJobOptions for the Rust IPP encoder.

/**
 * Builds the IPP job-template attribute plan from a normalized payload.
 *
 * The rules are the engine's (native/printer_core/src/ipp.rs, build_job_attribute_plan): the
 * keyword for each attribute, the scaling ladder, the attribute-check table and the page-range
 * token are all decided there. This function only puts the payload's raw fields on the wire and
 * reads the plan back, so there is one copy of every mapping instead of two.
 */
fun buildIppJobAttributePlan(
    payload: PrintPayload,
    copiesOverride: Int? = null,
    /**
     * The print-scaling keywords this printer reported (`print-scaling-supported`). Null means the
     * device is unknown. An empty set is silence, not a denial, and reads the same as null.
     */
    reportedScalings: Set<String>? = null,
    /**
     * What the printer reported about the other attributes the plan sends, in its own words. Null
     * means nothing is known and every attribute is sent as it always was.
     */
    reportedKeywords: ReportedPrintKeywords? = null
): IppJobAttributePlan {
    val request = JSONObject()
        .put("copies", payload.copies)
        .put("paperSize", payload.paperSize.name)
        .put("paperSource", payload.paperSource.name)
        .put("paperSourceWire", payload.paperSourceWire)
        .put("duplexMode", payload.duplexMode.name)
        .put("colorMode", payload.colorMode.name)
        .put("quality", payload.quality.name)
        .put("orientation", payload.orientation.name)
        .put("mediaType", payload.mediaType)
        .put("scalingMode", payload.scalingMode)
        .put("pageRange", payload.pageRange)
        .put("margins", payload.margins)
    copiesOverride?.let { request.put("copiesOverride", it) }
    reportedScalings?.let { keywords -> request.put("reportedScalings", JSONArray(keywords.toList())) }
    reportedKeywords?.let { report ->
        request.put(
            "reportedKeywords",
            JSONObject()
                .put("mediaSizes", JSONArray(report.mediaSizes.toList()))
                .put("mediaSources", JSONArray(report.mediaSources.toList()))
                .put("sides", JSONArray(report.sides.toList()))
                .put("colorModes", JSONArray(report.colorModes.toList()))
                .put("qualities", JSONArray(report.qualities.toList()))
                .put("mediaTypes", JSONArray(report.mediaTypes.toList()))
        )
    }
    val answer = JSONObject(RustNetBridge.ippJobAttributePlan(request.toString()))
    if (answer.has("planError")) {
        // An empty plan would send no attributes at all; a plan that could not be built says so.
        throw IllegalStateException("IPP job attribute plan did not build: ${answer.optString("planError")}")
    }
    val checks = answer.optJSONArray("attributeChecks") ?: JSONArray()
    return IppJobAttributePlan(
        copies = answer.optInt("copies", 1),
        pageRange = answer.optString("pageRange"),
        media = answer.optString("media"),
        mediaSource = answer.optString("mediaSource"),
        sides = answer.optString("sides"),
        printColorMode = answer.optString("printColorMode"),
        printQuality = answer.optInt("printQuality", 0),
        printScaling = answer.optString("printScaling"),
        marginsPreset = answer.optString("marginsPreset"),
        orientation = answer.optString("orientation"),
        mediaType = answer.optString("mediaType"),
        scalingNote = answer.optString("scalingNote"),
        attributeChecks = (0 until checks.length()).map { index ->
            val check = checks.optJSONObject(index)
            AttributeCheck(
                field = check.optString("field"),
                keyword = check.optString("keyword"),
                status = AttributeCheckStatus.valueOf(check.optString("status"))
            )
        }
    )
}

/**
 * Page-range dedup for a canonical plan: when ANY prepared document was already
 * filtered to the selected pages, the filtered file IS the selection and the IPP
 * page-ranges attribute must NOT also be set (returns "All"). Otherwise the plan's
 * range travels with the payload for the IPP attribute.
 */
fun effectivePageRange(plan: CanonicalPrintPlan): String =
    RustNetBridge.effectivePageRange(
        hasPreparedFilteredDocument = plan.hasPreparedFilteredDocument,
        pageRangeText = plan.pageRangeText,
        payloadPageRange = plan.effectivePayload.pageRange
    )

/** Outcome of the IPP copies decision for one Print-Job. */
data class IppCopiesDecision(
    /** Copies encoded in the Print-Job `copies` attribute. */
    val effectiveCopies: Int,
    /** True only when the printer demonstrably cannot honor the requested copies. */
    val fallbackAuthorized: Boolean,
    /** Which copies still need separate single-copy jobs (empty when none). */
    val fallbackCopies: IntRange
)

/**
 * Decides the copies strategy for an IPP Print-Job. The per-copy fallback fires ONLY
 * on demonstrable evidence: the endpoint REPORTED its copies-supported range AND that
 * report says the requested count is not supported. When the endpoint stays silent
 * (copiesSupportedReported=false) we send the requested count as the attribute and
 * never guess-compound with extra single-copy jobs.
 *
 * @param copiesSupportedReported true when the printer reported copies-supported values.
 * @param supportsRequestedCopies the endpoint's reported verdict for the requested count
 *        (meaningful only when reported=true).
 */
fun ippCopiesDecision(
    requestedCopies: Int,
    copiesSupportedReported: Boolean,
    supportsRequestedCopies: Boolean
): IppCopiesDecision {
    val answer = JSONObject(
        RustNetBridge.ippCopiesDecisionJson(requestedCopies, copiesSupportedReported, supportsRequestedCopies)
    )
    val first = if (answer.isNull("fallbackFirst")) null else answer.optInt("fallbackFirst")
    val last = if (answer.isNull("fallbackLast")) null else answer.optInt("fallbackLast")
    return IppCopiesDecision(
        effectiveCopies = answer.optInt("effectiveCopies", 1),
        fallbackAuthorized = answer.optBoolean("fallbackAuthorized", false),
        fallbackCopies = if (first != null && last != null && last >= first) first..last else IntRange.EMPTY
    )
}

/**
 * Framing transports (RAW 9100, USB, BT SPP) apply copies by repeating the framed
 * payload exactly [copies] times; each frame declares @PJL SET COPIES=1 so the
 * printer never applies copies a second time on top of the repetition.
 * The @PJL SET COPIES=1 contract is constant by design.
 */
const val PJL_FRAME_COPIES_VALUE: Int = 1

fun framingRepetitionCount(copies: Int): Int = copies.coerceIn(1, 999)

/**
 * Sane per-transport payload byte limits (payload hygiene, spec E): refuse before
 * connecting instead of streaming garbage for minutes. Bluetooth SPP is by far the
 * slowest link, hence the tightest cap.
 */
object TransportPayloadLimits {
    const val MAX_BLUETOOTH_BYTES: Long = 8L * 1024 * 1024        // 8 MiB
    const val MAX_USB_BYTES: Long = 32L * 1024 * 1024             // 32 MiB
    const val MAX_NETWORK_BYTES: Long = 64L * 1024 * 1024         // 64 MiB (IPP/RAW/LPD)

    fun maxBytes(isBluetooth: Boolean, isUsb: Boolean): Long = when {
        isBluetooth -> MAX_BLUETOOTH_BYTES
        isUsb -> MAX_USB_BYTES
        else -> MAX_NETWORK_BYTES
    }

    fun transportLabel(isBluetooth: Boolean, isUsb: Boolean): String = when {
        isBluetooth -> "Bluetooth"
        isUsb -> "USB"
        else -> "Network"
    }

    /**
     * Pre-send validation: empty payload refused; payload (and, for framing
     * transports, the total after repetition) must fit the transport limit.
     * Throws [IllegalArgumentException] with a clear message — never falls back
     * and never silently truncates.
     */
    fun validateOutgoingPayload(
        bytes: ByteArray,
        isBluetooth: Boolean,
        isUsb: Boolean,
        framingRepetitions: Int = 1
    ) {
        if (bytes.isEmpty()) {
            throw IllegalArgumentException("Print payload is empty — nothing was sent.")
        }
        val repetitions = framingRepetitionCount(framingRepetitions)
        val totalBytes = bytes.size.toLong() * repetitions
        val maxBytes = maxBytes(isBluetooth, isUsb)
        if (totalBytes > maxBytes) {
            val label = transportLabel(isBluetooth, isUsb)
            throw IllegalArgumentException(
                "Print payload too large for $label transport: $totalBytes bytes " +
                    "(document ${bytes.size} x $repetitions) exceeds the $maxBytes-byte limit. " +
                    "Split the document or reduce the page range."
            )
        }
    }
}
