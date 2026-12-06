package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PrintQuality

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

/**
 * Spec 6.3 / 6.20: the same rule for every attribute the plan sends, in one place.
 *
 * A printer that reported nothing about an attribute has said neither yes nor no, so the keyword
 * goes out as it always did and the table records SILENCE. A printer that reported a list and does
 * not list the keyword has said no, so the attribute is omitted and the printer's own default
 * applies - never a keyword the device never claimed. Orientation is recorded NOT_CHECKABLE
 * because no orientation list exists anywhere in the engine.
 */
private fun resolveKeyword(
    field: String,
    keyword: String,
    reported: Set<String>?,
    checks: MutableList<AttributeCheck>
): String {
    if (keyword.isBlank()) {
        checks += AttributeCheck(field, "", AttributeCheckStatus.NOT_CHOSEN)
        return ""
    }
    val words = reported
        ?.map { it.trim().lowercase(java.util.Locale.US) }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
    if (words.isNullOrEmpty()) {
        checks += AttributeCheck(field, keyword, AttributeCheckStatus.SILENCE)
        return keyword
    }
    if (keyword.trim().lowercase(java.util.Locale.US) in words) {
        checks += AttributeCheck(field, keyword, AttributeCheckStatus.MATCHED)
        return keyword
    }
    checks += AttributeCheck(field, keyword, AttributeCheckStatus.NOT_IN_REPORT)
    return ""
}

/** Copies is encoded exactly once per IPP job; the value is sanitized here. */
fun ippAttributeCopies(copies: Int): Int = copies.coerceIn(1, 999)

// P-2/P-3 integration complete: buildIppJobAttributePlan emits plan.orientation /
// plan.mediaType, and PrinterRepository.PrintPayload.toIppJobOptions copies both
// into RustNetBridge.IppJobOptions for the Rust IPP encoder.

/** Builds the IPP job-template attribute plan from a normalized payload. */
fun buildIppJobAttributePlan(
    payload: PrintPayload,
    copiesOverride: Int? = null,
    /**
     * The print-scaling keywords this printer reported (`print-scaling-supported`). Null means the
     * device is unknown and the plan behaves exactly as it did before this parameter existed. An
     * empty set is silence, not a denial, and is treated the same as null.
     */
    reportedScalings: Set<String>? = null,
    /**
     * What the printer reported about the other attributes the plan sends, in its own words. Null
     * means nothing is known and every attribute behaves exactly as it did before this parameter
     * existed.
     */
    reportedKeywords: ReportedPrintKeywords? = null
): IppJobAttributePlan {
    val mediaKeyword = when (payload.paperSize) {
        PaperSize.A4 -> "iso_a4_210x297mm"
        PaperSize.LETTER -> "na_letter_8.5x11in"
        PaperSize.LEGAL -> "na_legal_8.5x14in"
        PaperSize.A5 -> "iso_a5_148x210mm"
        // Nobody chose and the printer reported none: no media attribute, the printer decides.
        PaperSize.UNKNOWN -> ""
    }
    // 6.13-6.18: the keyword is the user's own choice, carried as a wire value, and the catalog is
    // the only place that produces one. The enum fallback stays for the paths that have no printer
    // report to read (a preset, a reprint of an older record). MP is "multipurpose" on the wire;
    // this plan used to send "manual" for it, which is a different physical feed on any device that
    // has both.
    val mediaSourceKeyword = payload.paperSourceWire.trim().ifEmpty {
        PaperSourceCatalog.wire(payload.paperSource)
    }
    val sidesKeyword = when (payload.duplexMode) {
        DuplexMode.SIMPLEX -> "one-sided"
        DuplexMode.DUPLEX_LONG -> "two-sided-long-edge"
        DuplexMode.DUPLEX_SHORT -> "two-sided-short-edge"
        DuplexMode.AUTO -> ""
    }
    val colorKeyword = when (payload.colorMode) {
        ColorMode.MONO -> "monochrome"
        ColorMode.COLOR -> "color"
        ColorMode.AUTO -> ""
    }
    val qualityEnum = when (payload.quality) {
        PrintQuality.DRAFT -> 3
        PrintQuality.NORMAL -> 4
        PrintQuality.HIGH -> 5
        // 0 is outside the registry range 3..5, so the Rust encoder omits print-quality.
        PrintQuality.UNKNOWN -> 0
    }
    // P-2 (RFC 8011 5.3.6): landscape -> enum 3, portrait -> enum 4, encoded by the
    // Rust engine as "orientation-requested"; the reverse variants (5/6) are NOT
    // claimed, so an unmapped token is omitted printer-side (printer default).
    val orientationToken = when (payload.orientation) {
        PageOrientation.LANDSCAPE -> "landscape"
        PageOrientation.PORTRAIT -> "portrait"
    }
    // P-3 (PWG 5100.13 media-type keywords): map the UI media-type tokens to the
    // standard IPP media-type keywords. Anything unknown/Auto stays blank so the
    // attribute is omitted and the printer's default media type applies.
    //   Plain -> "stationery"          (plain uncoated stock)
    //   Photo -> "photographic"        (glossy photo stock)
    //   Labels -> "labels"             (adhesive label stock)
    //   Envelope -> "envelope"         (envelope stock)
    //   Transparency -> "transparency" (overhead transparency)
    //   Thick/Heavy -> "stationery-heavy" (card/heavy stock)
    val mediaTypeToken = when (payload.mediaType.trim().lowercase(java.util.Locale.US)) {
        "plain" -> "stationery"
        "photo" -> "photographic"
        "labels" -> "labels"
        "envelope" -> "envelope"
        "transparency" -> "transparency"
        "thick", "heavy" -> "stationery-heavy"
        else -> ""
    }
    // What the user's choice means as a device keyword, before anything is known about the device.
    // "Fit to page", "fit" and "auto" are one family: each asks the device to fit the document to
    // the sheet, so each is sent as the printer's own "fit" when the printer reports it.
    val requestedScaling = when (payload.scalingMode.trim().lowercase(java.util.Locale.US)) {
        "fit to page", "fit", "auto" -> "fit"
        "fill" -> "fill"
        "actual size", "actual", "none" -> "none"
        else -> ""
    }
    // Resolve against what the printer reported for print-scaling-supported: the matching keyword
    // first, then "auto", then no attribute at all. A substitution is recorded rather than made
    // silently, so the job can say what was actually sent.
    val reportedScalingKeywords = reportedScalings
        ?.map { it.trim().lowercase(java.util.Locale.US) }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
    val scalingKeyword: String
    val scalingNote: String
    when {
        // Unknown device, or one that listed nothing: behave exactly as before this parameter
        // existed. Silence about scaling is not evidence that a mode is unsupported.
        reportedScalingKeywords.isNullOrEmpty() -> {
            scalingKeyword = when (requestedScaling) {
                "fit" -> "auto"
                "fill" -> "fill"
                "none" -> "none"
                else -> ""
            }
            scalingNote = ""
        }
        requestedScaling.isEmpty() -> {
            scalingKeyword = ""
            scalingNote = ""
        }
        requestedScaling in reportedScalingKeywords -> {
            scalingKeyword = requestedScaling
            scalingNote = ""
        }
        "auto" in reportedScalingKeywords -> {
            scalingKeyword = "auto"
            scalingNote = "print-scaling: the printer does not report $requestedScaling; sent auto instead."
        }
        else -> {
            scalingKeyword = ""
            scalingNote = "print-scaling: the printer reports " +
                reportedScalingKeywords.sorted().joinToString(",") +
                " and none of them matches $requestedScaling; no print-scaling attribute sent."
        }
    }
    // Blank/"All" => the bridge encodes NO page-ranges attribute. Pre-filtered
    // documents must arrive here with "All" so the attribute is never double-applied.
    val pageRangeToken = payload.pageRange.trim().let {
        if (it.equals("all", ignoreCase = true) || it.equals("الكل", true) || it == "*") "" else it
    }
    // One table for every keyword about to be sent, checked against what the printer reported.
    val checks = mutableListOf<AttributeCheck>()
    val finalMedia = resolveKeyword("media", mediaKeyword, reportedKeywords?.mediaSizes, checks)
    val finalMediaSource = resolveKeyword("mediaSource", mediaSourceKeyword, reportedKeywords?.mediaSources, checks)
    val finalSides = resolveKeyword("sides", sidesKeyword, reportedKeywords?.sides, checks)
    val finalColor = resolveKeyword("printColorMode", colorKeyword, reportedKeywords?.colorModes, checks)
    val finalQuality = resolveKeyword(
        "printQuality",
        if (qualityEnum == 0) "" else qualityEnum.toString(),
        reportedKeywords?.qualities,
        checks
    ).toIntOrNull() ?: 0
    val finalMediaType = resolveKeyword("mediaType", mediaTypeToken, reportedKeywords?.mediaTypes, checks)
    if (orientationToken.isNotEmpty()) {
        // No orientation list exists in the engine, so this cannot be checked. It is recorded as
        // uncheckable and sent as it always was, rather than being called fine or refused.
        checks += AttributeCheck("orientation", orientationToken, AttributeCheckStatus.NOT_CHECKABLE)
    }
    return IppJobAttributePlan(
        copies = ippAttributeCopies(copiesOverride ?: payload.copies),
        pageRange = pageRangeToken,
        media = finalMedia,
        mediaSource = finalMediaSource,
        sides = finalSides,
        printColorMode = finalColor,
        printQuality = finalQuality,
        printScaling = scalingKeyword,
        scalingNote = scalingNote,
        marginsPreset = payload.margins.trim(),
        orientation = orientationToken,
        mediaType = finalMediaType,
        attributeChecks = checks.toList()
    )
}

/**
 * Page-range dedup for a canonical plan: when ANY prepared document was already
 * filtered to the selected pages, the filtered file IS the selection and the IPP
 * page-ranges attribute must NOT also be set (returns "All"). Otherwise the plan's
 * range travels with the payload for the IPP attribute.
 */
fun effectivePageRange(plan: CanonicalPrintPlan): String {
    return if (plan.hasPreparedFilteredDocument) {
        "All"
    } else {
        plan.pageRangeText.ifBlank { plan.effectivePayload.pageRange.ifBlank { "All" } }
    }
}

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
    val safe = ippAttributeCopies(requestedCopies)
    if (safe <= 1) return IppCopiesDecision(effectiveCopies = 1, fallbackAuthorized = false, fallbackCopies = IntRange.EMPTY)
    val demonstrablyUnsupported = copiesSupportedReported && !supportsRequestedCopies
    return if (demonstrablyUnsupported) {
        IppCopiesDecision(
            effectiveCopies = 1,
            fallbackAuthorized = true,
            fallbackCopies = 2..safe
        )
    } else {
        IppCopiesDecision(effectiveCopies = safe, fallbackAuthorized = false, fallbackCopies = IntRange.EMPTY)
    }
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
