package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol

/**
 * Spec 34.26: what a margin on a job can honestly be, per path.
 *
 * The two paths that can carry a margin do not have the same provenance and must not be labelled the
 * same. IPP margins are bounded by what the printer advertised in media-*-margin-supported, so a value
 * inside those bounds can be called the printer's; a value clamped to fit says it was clamped.
 * Android PrintAttributes.setMinMargins is the app's own choice applied by the framework - the printer
 * said nothing about it - so that path is CHOSEN and can never be PRINTER_SAID. RAW, LPD, USB and
 * Bluetooth carry document bytes with no attribute channel at all, so a margin there is NOT_AVAILABLE
 * and the picker says so instead of showing a control that does nothing.
 */
enum class MarginProvenance {
    /** Bounded by what the printer advertised, and inside those bounds. */
    PRINTER_SAID,

    /** The app's own choice; the printer did not constrain it. */
    CHOSEN,

    /** The path cannot carry a margin at all. */
    NOT_AVAILABLE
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
    val provenance: MarginProvenance,
    val clamped: Boolean
) {
    /** The sentence the UI shows. Empty when nothing needs saying. */
    val noteAr: String
        get() = when {
            provenance == MarginProvenance.NOT_AVAILABLE -> MarginPolicy.NOT_AVAILABLE_NOTE
            clamped -> "طُبِّق هامش $appliedMm مم بدل $requestedMm مم التي طلبتها، لأن هذا أقل هامش أعلنت الطابعة أنها تطبعه."
            else -> ""
        }
}

object MarginPolicy {
    /** The byte-only paths cannot carry a margin; this is a finding about the path, not a gap. */
    const val NOT_AVAILABLE_NOTE =
        "الهوامش غير متاحة على مسار الطباعة هذا (RAW أو LPD أو USB أو Bluetooth): المسار لا يحمل خصائص طباعة، فلا يمكن ضبط الهامش."

    /** IPP can carry it, but nothing sends it yet, so the control stays diagnostic until the send lands. */
    const val IPP_NOT_SENT_YET_NOTE =
        "لم تُرسل الهوامش بعد على مسار IPP، فخيار الهامش تشخيصي حتى يُرسَل مع المهة."

    fun pathFor(protocol: PrinterProtocol): MarginPath = when (protocol) {
        PrinterProtocol.IPP -> MarginPath.IPP
        else -> MarginPath.BYTES_ONLY
    }

    /**
     * The Android path: the framework applies the margin, the printer said nothing, so this is CHOSEN
     * whatever the value. There is no branch here that can return PRINTER_SAID.
     */
    fun resolveAndroid(requestedMm: Int): MarginChoice {
        val wanted = requestedMm.coerceAtLeast(0)
        return MarginChoice(wanted, wanted, MarginProvenance.CHOSEN, clamped = false)
    }

    /**
     * The IPP path. [printerMinMarginMm] is the smallest margin the printer advertised it can print
     * (ippMinMarginMm, from media-*-margin-supported). Null means it advertised none: nothing
     * constrains the value, so it is the app's choice rather than the printer's.
     */
    fun resolveIpp(requestedMm: Int, printerMinMarginMm: Int?): MarginChoice {
        val wanted = requestedMm.coerceAtLeast(0)
        val minimum = printerMinMarginMm?.takeIf { it > 0 }
            ?: return MarginChoice(wanted, wanted, MarginProvenance.CHOSEN, clamped = false)
        if (wanted >= minimum) {
            return MarginChoice(wanted, wanted, MarginProvenance.PRINTER_SAID, clamped = false)
        }
        return MarginChoice(wanted, minimum, MarginProvenance.PRINTER_SAID, clamped = true)
    }

    /** RAW, LPD, USB, Bluetooth: no attribute channel, so nothing is applied and nothing is claimed. */
    fun resolveBytesOnly(requestedMm: Int): MarginChoice =
        MarginChoice(requestedMm.coerceAtLeast(0), 0, MarginProvenance.NOT_AVAILABLE, clamped = false)

    /** What the picker says about margins on this path, in place of a dead control. */
    fun noteFor(path: MarginPath): String = when (path) {
        MarginPath.IPP -> IPP_NOT_SENT_YET_NOTE
        MarginPath.ANDROID_PRINT_ATTRIBUTES -> ""
        MarginPath.BYTES_ONLY -> NOT_AVAILABLE_NOTE
    }
}
