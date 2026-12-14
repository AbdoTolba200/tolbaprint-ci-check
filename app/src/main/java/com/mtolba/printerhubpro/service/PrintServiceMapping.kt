package com.mtolba.printerhubpro.service

import android.print.PrintAttributes
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.printing.IppLayoutCapabilities

/**
 * Pure mapping rules for the system Android PrintService (Phase 9), kept free of
 * android.printservice.* imports so they can be unit tested on the JVM
 * (android.print.PrintAttributes constants are compile-time ints, JVM-safe).
 *
 * Truth rules:
 *  - Every saved, non-ignored printer with a usable name is EXPOSED in the system
 *    print dialog; only printers whose availability is VERIFIED (reachability
 *    REACHABLE, onlineTruth ONLINE, or a successful last ping, with fresh lastSeen)
 *    are advertised as ready (IDLE/BUSY). Offline/unreachable/stale ones are exposed
 *    with the truthful UNAVAILABLE status instead of disappearing silently.
 *  - Capability claims (paper sizes, color, duplex) come only from the persisted
 *    capability snapshot strings; unknown options are never invented.
 */
object PrintServiceMapping {

    const val TRACE_ID_PREFIX = "PRINTSERVICE"
    const val MIN_COPIES = 1
    const val MAX_COPIES = 999

    /**
     * A persisted printer whose lastSeen is older than this is treated as having STALE
     * truth: even if reachabilityTruth/onlineTruth still claim online, the system print
     * dialog must show UNAVAILABLE until TolbaPrint refreshes it.
     */
    const val STALE_LAST_SEEN_MS: Long = 10L * 60L * 1000L // 10 minutes

    /**
     * Debounce applied to the repository printer Flow before diffing into the system
     * discovery session (prevents update flooding while TolbaPrint scans/monitors).
     */
    const val SESSION_REFRESH_DEBOUNCE_MS: Long = 500L

    /**
     * Canonical paper-size tokens persisted in PrinterDevice.supportedPaperSizes: every size the
     * enum can name. Derived rather than listed, so widening [PaperSize] cannot leave this list
     * behind and quietly drop a size a stored row already carries.
     */
    val KNOWN_PAPER_SIZE_TOKENS: List<String> =
        PaperSize.entries.filter { it != PaperSize.UNKNOWN }.map { it.name }

    /**
     * Eligibility predicate for offering a saved printer as READY in the system print
     * dialog. Honest by design: a printer counts as available only when its
     * availability is verified (reachabilityTruth == REACHABLE, onlineTruth == ONLINE,
     * or lastPingOk).
     */
    fun shouldOfferPrinter(
        ignored: Boolean,
        ip: String,
        reachabilityTruth: String,
        onlineTruth: String,
        lastPingOk: Boolean
    ): Boolean {
        if (ignored) return false
        if (ip.isBlank()) return false
        return isVerifiedAvailable(reachabilityTruth, onlineTruth, lastPingOk)
    }

    /**
     * Availability evidence check (no ignored/ip filtering): direct truth tokens or a
     * successful last ping count as verified availability.
     */
    fun isVerifiedAvailable(
        reachabilityTruth: String,
        onlineTruth: String,
        lastPingOk: Boolean
    ): Boolean {
        if (reachabilityTruth.equals("REACHABLE", ignoreCase = true)) return true
        if (onlineTruth.equals("ONLINE", ignoreCase = true)) return true
        return lastPingOk
    }

    fun shouldOfferPrinter(printer: PrinterDevice): Boolean = shouldOfferPrinter(
        ignored = printer.ignored,
        ip = printer.ip,
        reachabilityTruth = printer.reachabilityTruth,
        onlineTruth = printer.onlineTruth,
        lastPingOk = printer.lastPingOk
    )

    /**
     * Inclusion predicate for the system print dialog DESTINATION LIST. Every saved,
     * non-ignored TolbaPrint printer with a usable name is exposed — including
     * offline/unreachable ones, which are then advertised with the truthful
     * UNAVAILABLE status (greyed out) instead of silently disappearing.
     */
    fun includePrinterInSession(
        ignored: Boolean,
        customName: String,
        name: String,
        ip: String
    ): Boolean {
        if (ignored) return false
        return displayPrinterName(customName, name, ip).isNotBlank()
    }

    /**
     * 6.3: the media sizes the system dialog may offer for this printer.
     *
     * The printer's own keywords win when the row stored them (ippMediaKeywordsReported): that is
     * the only list that can carry B5, executive or A3. A row written before that key existed falls
     * back to its four canonical names, so an existing printer keeps exactly what it had and no
     * stored row is rewritten. A keyword that cannot be resolved to a framework size is dropped
     * rather than replaced with a guess.
     *
     * A keyword the job cannot carry back is dropped for the same reason: the dialog's answer comes
     * home through [mapFrameworkMediaSizeId], and an id that maps to null is read by the caller as
     * "the dialog did not specify", so the job would go out at the row's stored default while the
     * dialog showed the user a size that was never sent. Both filters are the same rule - the dialog
     * may only offer what the send can honour - and a keyword that resolves to a size passes both,
     * because the job carries it as the printer's own keyword.
     */
    fun advertisedMediaSizeTokens(printer: PrinterDevice): List<String> {
        val reported = com.mtolba.printerhubpro.printing.ReportedMediaSizes
            .storedKeywords(printer.capabilitiesJson)
        if (reported != null) {
            return reported.filter {
                com.mtolba.printerhubpro.printing.ReportedMediaSizes.resolve(it) != null &&
                    mapFrameworkMediaSizeId(it) != null
            }
        }
        return parsePaperSizeTokens(printer.supportedPaperSizes)
    }

    /**
     * The framework requires at least one media size, and A4 is not invented for a printer that
     * reported none, so such a printer is not offered to the system print dialog. The app's own
     * flow still prints to it with media omitted (the printer uses its own default).
     */
    fun includePrinterInSession(printer: PrinterDevice): Boolean =
        advertisedMediaSizeTokens(printer).isNotEmpty() &&
            includePrinterInSession(
                ignored = printer.ignored,
                customName = printer.customName,
                name = printer.name,
                ip = printer.ip
            )

    /**
     * The REAL printer name, always: user's custom name, else the discovered/actual
     * printer name, else the ip. The app name is never substituted for a printer name.
     */
    fun displayPrinterName(customName: String, name: String, ip: String): String {
        return customName.ifBlank { name }.ifBlank { ip }.trim()
    }

    /**
     * Stale-truth guard: lastSeen older than [staleThresholdMs] (and not in the future
     * — clock skew must not punish a printer) means the persisted state can no longer
     * back an "available" claim.
     */
    fun isLastSeenStale(
        lastSeen: Long,
        nowMillis: Long,
        staleThresholdMs: Long = STALE_LAST_SEEN_MS
    ): Boolean {
        if (nowMillis <= lastSeen) return false
        return nowMillis - lastSeen > staleThresholdMs
    }

    /**
     * Truthful status token for the system print dialog destination list, combining:
     *  - lastSeen freshness (stale truth => UNAVAILABLE, regardless of stored tokens),
     *  - the base truth mapping [printerStatusToken] (BUSY / IDLE / UNAVAILABLE),
     *  - lastPingOk as direct evidence of availability (consistent with
     *    [shouldOfferPrinter], which accepts a successful ping).
     */
    fun sessionPrinterStatusToken(
        reachabilityTruth: String,
        onlineTruth: String,
        lastPingOk: Boolean,
        lastSeen: Long,
        nowMillis: Long,
        staleThresholdMs: Long = STALE_LAST_SEEN_MS
    ): String {
        if (isLastSeenStale(lastSeen, nowMillis, staleThresholdMs)) return "UNAVAILABLE"
        when (printerStatusToken(reachabilityTruth, onlineTruth)) {
            "BUSY" -> return "BUSY"
            "IDLE" -> return "IDLE"
        }
        return if (lastPingOk) "IDLE" else "UNAVAILABLE"
    }

    /**
     * 6.3: the highest DPI the printer itself reported, or null when it reported none.
     *
     * This used to floor at 300 and return 300 for a printer that said nothing, so a 150 DPI
     * printer was advertised to the system dialog as a 300 DPI one. A number the printer never
     * named is not a capability claim the app gets to make.
     */
    fun maxResolutionDpi(raw: String): Int? {
        return raw.split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it > 0 }
            .maxOrNull()
    }

    /**
     * Default media token: the printer's persisted default when it is among the
     * advertised sizes, else the first advertised size (tokens may be empty when the printer reported no size —
     * [mediaSizeTokensForPrinter] never invents one).
     */
    fun defaultMediaSizeToken(defaultPaperSize: String, tokens: List<String>): String {
        val wanted = defaultPaperSize.trim()
        // Case-insensitive: the stored default is a canonical name ("A4") while the tokens may be
        // the printer's own lowercase keywords ("iso_a4_210x297mm").
        return tokens.firstOrNull { wanted.isNotEmpty() && it.equals(wanted, ignoreCase = true) }
            ?: tokens.firstOrNull()
            ?: ""
    }

    /**
     * Human description shown under the printer name in the system dialog: ip, model
     * hint, degraded-performance note and an explicit offline note when the printer is
     * advertised as UNAVAILABLE.
     */
    fun sessionPrinterDescription(
        ip: String,
        modelHint: String,
        onlineTruth: String,
        statusToken: String
    ): String {
        val parts = mutableListOf<String>()
        if (ip.isNotBlank()) parts += ip
        if (modelHint.isNotBlank()) parts += modelHint
        if (onlineTruth.equals("DEGRADED", ignoreCase = true)) parts += "أداء الطابعة منخفض"
        if (statusToken == "UNAVAILABLE") parts += "غير متاحة الآن — افتح TolbaPrint للتحديث"
        return parts.joinToString(" | ").ifBlank { "طابعة محفوظة في TolbaPrint" }
    }

    /**
     * Pure mapping PrinterDevice -> [PrinterSessionSnapshot]. Everything the system
     * dialog will display is decided here from the persisted snapshot strings; the
     * Android side only converts tokens to framework objects.
     */
    fun toSessionSnapshot(printer: PrinterDevice, nowMillis: Long): PrinterSessionSnapshot {
        val statusToken = sessionPrinterStatusToken(
            reachabilityTruth = printer.reachabilityTruth,
            onlineTruth = printer.onlineTruth,
            lastPingOk = printer.lastPingOk,
            lastSeen = printer.lastSeen,
            nowMillis = nowMillis
        )
        val mediaTokens = advertisedMediaSizeTokens(printer)
        val colorSupported = supportsColorMode(printer.supportedColorModes)
        return PrinterSessionSnapshot(
            printerId = printer.id,
            displayName = displayPrinterName(printer.customName, printer.name, printer.ip),
            description = sessionPrinterDescription(
                ip = printer.ip,
                modelHint = printer.modelHint,
                onlineTruth = printer.onlineTruth,
                statusToken = statusToken
            ),
            statusToken = statusToken,
            mediaSizeTokens = mediaTokens,
            defaultMediaToken = defaultMediaSizeToken(printer.defaultPaperSize, mediaTokens),
            colorSupported = colorSupported,
            defaultColorIsColor = colorSupported && printer.defaultColorMode.equals("COLOR", true),
            duplexLong = supportsLongEdgeDuplex(printer.supportedDuplexModes),
            duplexShort = supportsShortEdgeDuplex(printer.supportedDuplexModes),
            resolutionDpi = maxResolutionDpi(printer.supportedResolutions),
            // 6.3: the smallest margin this printer reported, or null when it reported none. Null
            // means the app claims nothing about margins; it does not mean "zero margins".
            minMarginMm = IppLayoutCapabilities.storedMinMarginMm(printer.capabilitiesJson)
        )
    }

    /** Parses the comma-separated canonical paper-size list; unknown tokens are dropped. */
    fun parsePaperSizeTokens(raw: String): List<String> {
        return raw.split(',')
            .map { it.trim().uppercase(java.util.Locale.US) }
            .filter { it in KNOWN_PAPER_SIZE_TOKENS }
            .distinct()
    }

    /** Parsed sizes. Empty when the printer reported none; no size is invented. */
    fun mediaSizeTokensForPrinter(raw: String): List<String> = parsePaperSizeTokens(raw)

    /** Canonical color-mode tokens (MONO/COLOR/AUTO) present in the snapshot string. */
    fun parseColorModeTokens(raw: String): List<String> {
        return raw.split(',')
            .map { it.trim().uppercase(java.util.Locale.US) }
            .filter { it == "MONO" || it == "COLOR" || it == "AUTO" }
            .distinct()
    }

    /** COLOR is claimed only when the snapshot explicitly lists it (AUTO is not proof). */
    fun supportsColorMode(raw: String): Boolean = "COLOR" in parseColorModeTokens(raw)

    /** Canonical duplex tokens (SIMPLEX/DUPLEX_LONG/DUPLEX_SHORT/AUTO) in the snapshot. */
    fun parseDuplexTokens(raw: String): List<String> {
        return raw.split(',')
            .map { it.trim().uppercase(java.util.Locale.US) }
            .filter { it == "SIMPLEX" || it == "DUPLEX_LONG" || it == "DUPLEX_SHORT" || it == "AUTO" }
            .distinct()
    }

    fun supportsLongEdgeDuplex(raw: String): Boolean = "DUPLEX_LONG" in parseDuplexTokens(raw)
    fun supportsShortEdgeDuplex(raw: String): Boolean = "DUPLEX_SHORT" in parseDuplexTokens(raw)

    /**
     * Truthful PrinterInfo status token: "IDLE", "BUSY" or "UNAVAILABLE".
     * ACTIVE is never produced here; the framework marks a printer active only while
     * one of its jobs is actually running.
     */
    fun printerStatusToken(reachabilityTruth: String, onlineTruth: String): String {
        val online = onlineTruth.trim().uppercase(java.util.Locale.US)
        val reach = reachabilityTruth.trim().uppercase(java.util.Locale.US)
        return when {
            online == "BUSY" -> "BUSY"
            online == "ONLINE" || reach == "REACHABLE" -> "IDLE"
            else -> "UNAVAILABLE"
        }
    }

    /** Copies come from the framework job; clamp into the same 1..999 band the repo uses. */
    fun clampCopies(copies: Int): Int = copies.coerceIn(MIN_COPIES, MAX_COPIES)

    /** Trace id format for jobs submitted from the print service: PRINTSERVICE_<epochMillis>. */
    fun buildTraceId(nowMillis: Long): String = "${TRACE_ID_PREFIX}_$nowMillis"

    fun isValidTraceId(traceId: String): Boolean {
        return Regex("^${TRACE_ID_PREFIX}_\\d+$").matches(traceId)
    }

    /**
     * Framework job ids and labels are untrusted input for a file name: strip everything
     * outside [A-Za-z0-9._-], collapse dot runs (no ".."), trim dot/underscore edges and
     * always end with .pdf (the spool is a PDF produced by the Android print framework).
     */
    fun safeSpoolFileName(rawJobLabelOrId: String): String {
        val base = rawJobLabelOrId.substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .replace(Regex("\\.{2,}"), ".")
            .take(80)
            .trim('_', '.')
        val safeBase = base.ifBlank { "job" }
        return "$safeBase.pdf"
    }

    // ---- PrintAttributes → Canonical-plan mappings (spec §4.3) ---------------
    // Null = "the dialog did not specify" → the printer preset default stays.

    fun mapFrameworkColorMode(colorMode: Int?): ColorMode? = when (colorMode) {
        PrintAttributes.COLOR_MODE_COLOR -> ColorMode.COLOR
        PrintAttributes.COLOR_MODE_MONOCHROME -> ColorMode.MONO
        else -> null
    }

    fun mapFrameworkDuplex(duplexMode: Int?): DuplexMode? = when (duplexMode) {
        PrintAttributes.DUPLEX_MODE_LONG_EDGE -> DuplexMode.DUPLEX_LONG
        PrintAttributes.DUPLEX_MODE_SHORT_EDGE -> DuplexMode.DUPLEX_SHORT
        PrintAttributes.DUPLEX_MODE_NONE -> DuplexMode.SIMPLEX
        else -> null
    }

    // Orientation is intentionally NOT mapped: android.print.PrintAttributes exposes no
    // orientation getter — the framework bakes orientation into the rendered spool PDF
    // itself, so the backend must not second-guess it.

    /**
     * The media sizes this app can name, as the PWG prefix of their framework ids, one table read in
     * both directions: [mapFrameworkMediaSizeId] reads the dialog's answer through these entries, and
     * a keyword that matches none of them still round-trips as the printer's own keyword
     * (PrintPayload.paperSizeWire) with [PaperSize.UNKNOWN] as its typed projection.
     *
     * What the table adds is a name: a job record and the app's own pickers can say "B5" instead of
     * "some size the enum cannot say". A size missing here is not a size the dialog refuses to offer.
     */
    private val CARRYABLE_MEDIA_IDS: List<Pair<String, PaperSize>> = listOf(
        "iso_a4" to PaperSize.A4,
        "iso_a3" to PaperSize.A3,
        "iso_a5" to PaperSize.A5,
        "iso_a6" to PaperSize.A6,
        "iso_b5" to PaperSize.B5,
        "jis_b5" to PaperSize.JIS_B5,
        "na_letter" to PaperSize.LETTER,
        "na_legal" to PaperSize.LEGAL,
        "na_ledger" to PaperSize.LEDGER,
        "na_tabloid" to PaperSize.TABLOID
    )

    /**
     * Framework MediaSize ids are free-form ("iso_a4_210x297mm", "na_letter_8.5x11in"...). Every id
     * that names a size comes back non-null, so the caller can tell "the dialog did not specify"
     * (null) from "the dialog chose a size": a named size maps to its enum value, and any other id
     * that resolves to a size maps to [PaperSize.UNKNOWN], which is not a refusal - the keyword
     * itself travels in PrintPayload.paperSizeWire and is what the printer receives.
     *
     * `na_govt-letter_8x10in` is its own PWG size and is not folded into LETTER: 8x10in sent as
     * 8.5x11in is a different page. It resolves, so it round-trips as itself. The spelling is the
     * registry's - PWG 5101.1-2023 registers na_govt-letter_8x10in, and ipp.rs lists it that way -
     * because a keyword this app invents is a keyword the printer ignores.
     */
    fun mapFrameworkMediaSizeId(mediaSizeId: String?): PaperSize? {
        val id = mediaSizeId?.trim()?.lowercase(java.util.Locale.US).orEmpty()
        if (id.isEmpty()) return null
        CARRYABLE_MEDIA_IDS.firstOrNull { (prefix, _) -> id.startsWith(prefix) }?.let { return it.second }
        // Unnamed but carryable: a size this enum has no word for. Not null, because the dialog did
        // choose something and the job can carry it back as its own keyword.
        return if (carryableMediaKeyword(id) != null) PaperSize.UNKNOWN else null
    }

    /**
     * 34.26: the margin the system print dialog chose, as the whole-millimetre number the app carries.
     *
     * [PrintAttributes.Margins] holds four edges in mils, thousandths of an inch. The app carries one number, so the
     * widest of the four edges is taken: one margin that clears every edge keeps the content inside the page, and a
     * narrower number would let it run into whichever edge the dialog set widest. Mils become millimetres at 0.0254
     * each, rounded to the nearest whole millimetre, which is the unit [PrintPayload.marginMm] is documented in.
     *
     * Null is "the dialog named no margin": the payload keeps whatever the preset held and the number stays absent,
     * which is not the same as zero. Zero is a real request for a page with no margin at all.
     */
    fun mapFrameworkMarginHundredths(margins: PrintAttributes.Margins?): Int? =
        margins?.let { mapFrameworkMarginHundredths(it.leftMils, it.topMils, it.rightMils, it.bottomMils) }

    /** The same rule over the four edges, so the arithmetic can be witnessed without an Android object. */
    fun mapFrameworkMarginHundredths(leftMils: Int, topMils: Int, rightMils: Int, bottomMils: Int): Int {
        val widest = maxOf(leftMils, topMils, rightMils, bottomMils).coerceAtLeast(0)
        // One conversion, to hundredths: a mil is 0.0254 mm, which is 2.54 hundredths of a millimetre.
        return Math.round(widest * MILS_TO_HUNDREDTHS).toInt()
    }

    /** Thousandths of an inch to hundredths of a millimetre: one mil is 2.54 hundredths. */
    private const val MILS_TO_HUNDREDTHS = 2.54

    /**
     * The keyword the job puts on the wire for a media id, or null when the engine's own registry
     * table is the whole answer - which is every size [CARRYABLE_MEDIA_IDS] names, because that table
     * knows the registry keyword for each of them.
     *
     * What is left are the sizes no enum can name, and the standard decides which of those may be
     * sent at all (PWG 5101.1-2023 §5.1.1):
     *  - a custom size is `custom_<size-name>_<w>x<h><unit>`, so bare dimensions after `custom_` are
     *    not a name that grammar produces and nothing is sent for them. The standard's own examples
     *    are `custom_max_18x36in` and `custom_min_2x3in`.
     *  - a media keyword is self-describing, so a name with no dimensions in it is not a size a
     *    printer can be asked for, and it is not sent either.
     *  - there is no `na_tabloid` in the registry: the tabloid row's self-describing name is
     *    `na_ledger_11x17in`, which is what the table answers for [PaperSize.TABLOID]. Sending
     *    `na_tabloid_11x17in` would get the size ignored and the printer's default printed.
     */
    fun carryableMediaKeyword(mediaSizeId: String?): String? {
        val id = mediaSizeId?.trim().orEmpty()
        if (id.isEmpty()) return null
        val lower = id.lowercase(java.util.Locale.US)
        if (CARRYABLE_MEDIA_IDS.any { (prefix, _) -> lower.startsWith(prefix) }) return null
        if (lower.startsWith("custom_")) return if (CUSTOM_WITH_NAME.matches(lower)) id else null
        if (lower.none { it.isDigit() }) return null
        return if (com.mtolba.printerhubpro.printing.ReportedMediaSizes.resolve(lower) != null) id else null
    }

    /** §5.1.1: `custom_<size-name>_<w>x<h><unit>`, with a non-empty size-name part. */
    private val CUSTOM_WITH_NAME = Regex("""^custom_[^_]+_\d+(?:\.\d+)?x\d+(?:\.\d+)?(?:mm|in)$""")

    /**
     * The payload a PrintService job carries, given what the framework dialog actually chose.
     *
     * A null argument means the dialog did not specify that option, so the printer's stored preset
     * stands in for it - except for the orientation, which the framework never reports at all: it
     * renders the spool PDF in the chosen orientation before handing it over, so the pages are
     * already laid out. [PrintPayload.orientationWire] is therefore blank unless the caller really
     * has a chosen orientation, because a value there tells the printer to rotate pages the
     * framework already placed. Blank is "nobody chose", not portrait, and it is what the app's own
     * direct path sends (FlutterFrontendActivity: "an absent argument is not a portrait choice").
     */
    fun printServicePayload(
        base: PrintPayload,
        colorMode: ColorMode?,
        duplexMode: DuplexMode?,
        paperSize: PaperSize?,
        mediaSizeId: String?,
        orientation: PageOrientation?,
        marginHundredthsOfMm: Int? = null
    ): PrintPayload {
        val choseSize = !mediaSizeId.isNullOrBlank()
        return base.copy(
            colorMode = colorMode ?: base.colorMode,
            duplexMode = duplexMode ?: base.duplexMode,
            paperSize = paperSize ?: base.paperSize,
            // A dialog that chose a size replaces the preset's answer, wire included: a size the enum
            // can name goes out through the engine's registry table, one it cannot travels as its own
            // keyword, and one that is not a keyword at all sends nothing. Only a dialog that chose
            // nothing leaves the preset's keyword standing.
            paperSizeWire = if (choseSize) carryableMediaKeyword(mediaSizeId).orEmpty() else base.paperSizeWire,
            orientation = orientation ?: base.orientation,
            orientationWire = orientation?.name.orEmpty(),
            // 34.26: the dialog's own margin, or the preset's when the dialog named none. Absent stays absent.
            // The framework gives ONE margin for the page and the app carries one value, so all four
            // edges of the payload are that value by construction - not a per-edge reading nobody made.
            marginHundredthsOfMm = marginHundredthsOfMm ?: base.marginHundredthsOfMm
        )
    }
}
