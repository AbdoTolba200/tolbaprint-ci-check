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
            clamped -> "Applied a $appliedMm mm margin instead of the $requestedMm mm you asked for, " +
                "because that is the smallest margin the printer says it can print."
            else -> ""
        }
}

object MarginPolicy {
    /** The byte-only paths cannot carry a margin; this is a finding about the path, not a gap. */
    const val NOT_AVAILABLE_NOTE =
        "الهوامش غير متاحة على مسار الطباعة هذا (RAW أو LPD أو USB أو Bluetooth): المسار لا يحمل خصائص طباعة، فلا يمكن ضبط الهامش."

    const val NOT_AVAILABLE_NOTE_EN =
        "Margins are not available on this print path (RAW, LPD, USB or Bluetooth): the path carries no print attributes, so a margin cannot be set."

    /** IPP can carry it, but nothing sends it yet, so the control stays diagnostic until the send lands. */
    const val IPP_NOT_SENT_YET_NOTE =
        "لم تُرسل الهوامش بعد على مسار IPP، فخيار الهامش تشخيصي حتى يُرسَل مع المهة."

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

    const val IPP_NOT_SENT_YET_NOTE_EN =
        "Margins are not sent on the IPP path yet, so this setting is diagnostic until it goes out with the job."

    /** What the picker says about margins on this path, in place of a dead control. */
    fun noteFor(path: MarginPath): String = when (path) {
        MarginPath.IPP -> IPP_NOT_SENT_YET_NOTE
        MarginPath.ANDROID_PRINT_ATTRIBUTES -> ""
        MarginPath.BYTES_ONLY -> NOT_AVAILABLE_NOTE
    }

    fun noteForEn(path: MarginPath): String = when (path) {
        MarginPath.IPP -> IPP_NOT_SENT_YET_NOTE_EN
        MarginPath.ANDROID_PRINT_ATTRIBUTES -> ""
        MarginPath.BYTES_ONLY -> NOT_AVAILABLE_NOTE_EN
    }
}
