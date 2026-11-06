package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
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
    val marginsPreset: String
)

/** Copies is encoded exactly once per IPP job; the value is sanitized here. */
fun ippAttributeCopies(copies: Int): Int = copies.coerceIn(1, 999)

/** Builds the IPP job-template attribute plan from a normalized payload. */
fun buildIppJobAttributePlan(
    payload: PrintPayload,
    copiesOverride: Int? = null
): IppJobAttributePlan {
    val mediaKeyword = when (payload.paperSize) {
        PaperSize.A4 -> "iso_a4_210x297mm"
        PaperSize.LETTER -> "na_letter_8.5x11in"
        PaperSize.LEGAL -> "na_legal_8.5x14in"
        PaperSize.A5 -> "iso_a5_148x210mm"
    }
    val mediaSourceKeyword = when (payload.paperSource) {
        PaperSource.TRAY1 -> "tray-1"
        PaperSource.TRAY2 -> "tray-2"
        PaperSource.MP -> "manual"
        PaperSource.AUTO -> ""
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
    }
    val scalingKeyword = when (payload.scalingMode.trim().lowercase(java.util.Locale.US)) {
        "fit to page", "fit", "auto" -> "auto"
        "fill" -> "fill"
        "actual size", "actual", "none" -> "none"
        else -> ""
    }
    // Blank/"All" => the bridge encodes NO page-ranges attribute. Pre-filtered
    // documents must arrive here with "All" so the attribute is never double-applied.
    val pageRangeToken = payload.pageRange.trim().let {
        if (it.equals("all", ignoreCase = true) || it.equals("الكل", true) || it == "*") "" else it
    }
    return IppJobAttributePlan(
        copies = ippAttributeCopies(copiesOverride ?: payload.copies),
        pageRange = pageRangeToken,
        media = mediaKeyword,
        mediaSource = mediaSourceKeyword,
        sides = sidesKeyword,
        printColorMode = colorKeyword,
        printQuality = qualityEnum,
        printScaling = scalingKeyword,
        marginsPreset = payload.margins.trim()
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
