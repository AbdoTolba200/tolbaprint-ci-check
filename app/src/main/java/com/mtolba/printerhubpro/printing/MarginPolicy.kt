package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol

/**
 * Spec 34.26: what a margin on a job can honestly be, per path.
 *
 * This names where the LIMIT came from - never who chose the value. The user always chooses the
 * margin; what differs between paths is what constrains it. On IPP the printer advertises a minimum
 * in media-*-margin-supported, so a value inside those bounds is bounded by the printer's own
 * advertisement and a value clamped to fit says it was clamped. Android PrintAttributes.setMinMargins
 * is applied by the framework with nothing advertised, so the app's choice is the only thing standing
 * behind the number. RAW, LPD, USB and Bluetooth carry document bytes with no attribute channel at
 * all, so the path cannot carry a margin and the picker says so instead of showing a dead control.
 */
enum class MarginLimitSource {
    /** The limit is the printer's own advertisement, and the value sits inside it. */
    PRINTER_ADVERTISED,

    /** No limit was advertised, so the app's choice is the only thing behind the number. */
    APP_CHOSEN,

    /** The path cannot carry a margin at all. */
    PATH_CANNOT_CARRY
}

enum class MarginPath { IPP, ANDROID_PRINT_ATTRIBUTES, BYTES_ONLY }

/**
 * The margin a job will carry: what the user asked for, what will be applied, and where that came
 * from. Both numbers are kept because a user who asked for 10 mm and got 5 mm needs to know which
 * they got, rather than seeing the number they typed echoed back.
 */
data class MarginChoice(
    val requestedMm: Int,
    val appliedMm: Int,
    val limitSource: MarginLimitSource,
    val clamped: Boolean
) {
    /**
     * The sentence the UI shows, in both languages, because the UI is bilingual and the rule is not.
     * The screen picks by locale; nothing translates these on the Dart side, so there is one rule and
     * not two that agree today. Empty when nothing needs saying.
     */
    val noteAr: String
        get() = when {
            limitSource == MarginLimitSource.PATH_CANNOT_CARRY -> MarginPolicy.NOT_AVAILABLE_NOTE
            clamped -> "طُبِّق هامش $appliedMm مم بدل $requestedMm مم التي طلبتها، لأن هذا أقل هامش أعلنت الطابعة أنها تطبعه."
            else -> ""
        }

    val noteEn: String
        get() = when {
            limitSource == MarginLimitSource.PATH_CANNOT_CARRY -> MarginPolicy.NOT_AVAILABLE_NOTE_EN
            // No article before the number: "a 8 mm" is wrong for 8, 11, 18 and 80, and an
            // a/an rule chosen by the leading digit is a bug factory the first time a value
            // changes. The sentence is built so it never needs one.
            clamped -> "Margin set to $appliedMm mm instead of the $requestedMm mm you asked for, " +
                "because that is the smallest margin the printer reports it can print."
            else -> ""
        }
}

/**
 * Spec 34.26: what a path can honestly do with a margin, as one answer for the screen.
 *
 * This exists so the picker's sentence and the clamp come from the same rule. A screen that computes
 * availability itself, and a payload that clamps itself, are two rules that agree until one of them
 * changes; then the screen describes a job that does not print.
 *
 * [canCarry] is false only where the path has no attribute channel at all (RAW, LPD, USB, Bluetooth).
 * The IPP path can carry the number even though nothing sends it yet - that gap is said in [noteAr] and
 * [noteEn], not by pretending the path cannot carry a margin.
 *
 * [absentCollapsesToZero] is the path's own limit: true where the path cannot express the difference
 * between "the user chose no margin" and "the user chose zero". The Android framework path is the one
 * that matters there - PrintAttributes.Margins.NO_MARGINS is an explicit zero, not a missing value.
 */
data class MarginAvailability(
    val path: MarginPath,
    val canCarry: Boolean,
    val printerMinMarginMm: Int?,
    val limitSource: MarginLimitSource?,
    val requestedMm: Int?,
    val appliedMm: Int?,
    val clamped: Boolean,
    val noteAr: String,
    val noteEn: String,
    val absentCollapsesToZero: Boolean
)

object MarginPolicy {
    /** The byte-only paths cannot carry a margin; this is a finding about the path, not a gap. */
    const val NOT_AVAILABLE_NOTE =
        "الهوامش غير متاحة على مسار الطباعة هذا (RAW أو LPD أو USB أو Bluetooth): المسار لا يحمل خصائص طباعة، فلا يمكن ضبط الهامش."

    const val NOT_AVAILABLE_NOTE_EN =
        "Margins are not available on this print path (RAW, LPD, USB or Bluetooth): the path carries no print attributes, so a margin cannot be set."

    fun pathFor(protocol: PrinterProtocol): MarginPath = when (protocol) {
        PrinterProtocol.IPP -> MarginPath.IPP
        else -> MarginPath.BYTES_ONLY
    }

    /**
     * The Android path: the framework applies the margin, the printer said nothing, so this is CHOSEN
     * whatever the value. There is no branch here that can return PRINTER_ADVERTISED.
     */
    fun resolveAndroid(requestedMm: Int): MarginChoice {
        val wanted = requestedMm.coerceAtLeast(0)
        return MarginChoice(wanted, wanted, MarginLimitSource.APP_CHOSEN, clamped = false)
    }

    /**
     * The IPP path. [printerMinMarginMm] is the smallest margin the printer advertised it can print
     * (ippMinMarginMm, from media-*-margin-supported). Null means it advertised none: nothing
     * constrains the value, so it is the app's choice rather than the printer's.
     */
    fun resolveIpp(requestedMm: Int, printerMinMarginMm: Int?): MarginChoice {
        val wanted = requestedMm.coerceAtLeast(0)
        val minimum = printerMinMarginMm?.takeIf { it > 0 }
            ?: return MarginChoice(wanted, wanted, MarginLimitSource.APP_CHOSEN, clamped = false)
        if (wanted >= minimum) {
            return MarginChoice(wanted, wanted, MarginLimitSource.PRINTER_ADVERTISED, clamped = false)
        }
        return MarginChoice(wanted, minimum, MarginLimitSource.PRINTER_ADVERTISED, clamped = true)
    }

    /** RAW, LPD, USB, Bluetooth: no attribute channel, so nothing is applied and nothing is claimed. */
    fun resolveBytesOnly(requestedMm: Int): MarginChoice =
        MarginChoice(requestedMm.coerceAtLeast(0), 0, MarginLimitSource.PATH_CANNOT_CARRY, clamped = false)

    /** What the picker says about margins on this path, in place of a dead control. */
    fun noteFor(path: MarginPath): String = when (path) {
        // The IPP path sends the margin as the media-col collection, so there is nothing to explain.
        MarginPath.IPP -> ""
        MarginPath.ANDROID_PRINT_ATTRIBUTES -> ""
        MarginPath.BYTES_ONLY -> NOT_AVAILABLE_NOTE
    }

    fun noteForEn(path: MarginPath): String = when (path) {
        // The IPP path sends the margin as the media-col collection, so there is nothing to explain.
        MarginPath.IPP -> ""
        MarginPath.ANDROID_PRINT_ATTRIBUTES -> ""
        MarginPath.BYTES_ONLY -> NOT_AVAILABLE_NOTE_EN
    }

    /**
     * Spec 34.26: whether the margin control may be offered on this path.
     *
     * AVAILABLE only where the path really sends or applies a margin. Two paths do: the Android
     * framework path, which sets minMargins and lets the framework honour it, and the IPP path, which
     * sends the number as the media-col collection (media-top/bottom/left/right-margin in hundredths of
     * a millimetre). The byte-only paths cannot carry a margin at all, so they are UNSUPPORTED, and
     * the sentence in [noteFor]/[noteForEn] says why: "unavailable" with no reason is its own small lie.
     */
    fun availabilityFor(path: MarginPath): OptionAvailability = when (path) {
        MarginPath.ANDROID_PRINT_ATTRIBUTES -> OptionAvailability.AVAILABLE
        MarginPath.IPP -> OptionAvailability.AVAILABLE
        MarginPath.BYTES_ONLY -> OptionAvailability.UNSUPPORTED
    }

    /**
     * Spec 34.26: the whole answer for one path, for the picker to state and for the payload to obey.
     *
     * [requestedMm] null means the user has chosen nothing: nothing is claimed, nothing is applied, and
     * the sentence is the path's own note (or empty where the path can carry a margin and the user
     * simply has not asked for one).
     */
    fun describe(path: MarginPath, printerMinMarginMm: Int?, requestedMm: Int?): MarginAvailability {
        val canCarry = path != MarginPath.BYTES_ONLY
        val collapses = path == MarginPath.ANDROID_PRINT_ATTRIBUTES || path == MarginPath.BYTES_ONLY
        if (requestedMm == null) {
            return MarginAvailability(
                path = path,
                canCarry = canCarry,
                printerMinMarginMm = printerMinMarginMm,
                limitSource = null,
                requestedMm = null,
                appliedMm = null,
                clamped = false,
                noteAr = noteFor(path),
                noteEn = noteForEn(path),
                absentCollapsesToZero = collapses
            )
        }
        val choice = when (path) {
            MarginPath.IPP -> resolveIpp(requestedMm, printerMinMarginMm)
            MarginPath.ANDROID_PRINT_ATTRIBUTES -> resolveAndroid(requestedMm)
            MarginPath.BYTES_ONLY -> resolveBytesOnly(requestedMm)
        }
        return MarginAvailability(
            path = path,
            canCarry = canCarry,
            printerMinMarginMm = printerMinMarginMm,
            limitSource = choice.limitSource,
            requestedMm = choice.requestedMm,
            appliedMm = choice.appliedMm,
            clamped = choice.clamped,
            noteAr = choice.noteAr,
            noteEn = choice.noteEn,
            absentCollapsesToZero = collapses
        )
    }
}
