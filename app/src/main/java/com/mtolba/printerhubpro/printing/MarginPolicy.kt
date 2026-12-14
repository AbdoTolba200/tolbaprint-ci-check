package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.nativecore.RustNetBridge

/**
 * Spec 34.26: what a margin on a job can honestly be, per path.
 *
 * This names where the LIMIT came from - never who chose the value. The user always chooses the
 * margin; what differs between paths is what constrains it. On IPP the printer advertises the margins
 * it can print to in media-*-margin-supported, so only a value from that set can be sent, and a value
 * moved to fit says it was moved. Android PrintAttributes.setMinMargins is applied by the framework
 * with nothing advertised, so the app's choice is the only thing standing behind the number. RAW, LPD,
 * USB and Bluetooth carry document bytes with no attribute channel at all, so the path cannot carry a
 * margin and the picker says so instead of showing a dead control.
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
 * The margin a job will carry, in hundredths of a millimetre: what the user asked for, what will be
 * applied, and where that came from. Both numbers are kept because a user who asked for 4.23 mm and got
 * 8.47 mm needs to know which they got, rather than seeing the number they typed echoed back.
 *
 * Hundredths is the unit because the printer's own advertisement is in hundredths: 8.47 mm is a margin
 * a device offers and a whole-millimetre field cannot hold. [requestedMm] and [appliedMm] are the
 * whole-millimetre views the older callers and the screen still read; they are derived, never stored,
 * so there is one number behind them.
 */
data class MarginChoice(
    val requestedHundredths: Int,
    val appliedHundredths: Int,
    val limitSource: MarginLimitSource,
    val clamped: Boolean,
    /**
     * What each edge will carry, keyed by [MarginValues.EDGES], when the engine answered per edge.
     * Empty for the paths and the choices the engine never saw. This is the truth when it is present:
     * [appliedHundredths] is then the top edge alone, kept for the callers that still show one number.
     */
    val appliedEdges: Map<String, Int> = emptyMap(),
    /** The edges the printer's own sets moved, in the order top, bottom, left, right. */
    val movedEdges: List<String> = emptyList(),
    /**
     * The engine's sentence, verbatim, when it moved an edge. It speaks about what the printer was
     * told and not about the page, because the app does not compose a margin into the document.
     */
    val sentence: String = "",
    /** Set when the rule refused: no margin may be sent, and this is the printer's own reason. */
    val refusal: String = ""
) {
    val requestedMm: Int get() = requestedHundredths / 100
    val appliedMm: Int get() = appliedHundredths / 100

    /**
     * The sentence the UI shows, in both languages, because the UI is bilingual and the rule is not.
     * The screen picks by locale; nothing translates these on the Dart side, so there is one rule and
     * not two that agree today. Empty when nothing needs saying.
     */
    val noteAr: String
        get() = when {
            refusal.isNotEmpty() -> refusal
            limitSource == MarginLimitSource.PATH_CANNOT_CARRY -> MarginPolicy.NOT_AVAILABLE_NOTE
            appliedEdges.values.distinct().size > 1 ->
                "طُبِّق الهامش على كل حافة على حدة: " +
                    MarginValues.EDGES.joinToString("، ") { edge ->
                        "${MarginValues.edgeNameAr(edge)} ${MarginValues.mmText(appliedEdges[edge] ?: 0)} مم"
                    } +
                    "، لأن هذه أقرب الهوامش التي أعلنت الطابعة أنها تطبعها."
            clamped -> "طُبِّق هامش ${MarginValues.mmText(appliedHundredths)} مم بدل ${MarginValues.mmText(requestedHundredths)} مم التي طلبتها، لأن هذا أقرب هامش أعلنت الطابعة أنها تطبعه."
            else -> ""
        }

    val noteEn: String
        get() = when {
            refusal.isNotEmpty() -> refusal
            limitSource == MarginLimitSource.PATH_CANNOT_CARRY -> MarginPolicy.NOT_AVAILABLE_NOTE_EN
            // The engine's own sentence wins: it is the rule's answer, and a second rendering of the
            // same move in Kotlin is how the two drift apart.
            sentence.isNotEmpty() -> sentence
            // No article before the number: "a 8 mm" is wrong for 8, 11, 18 and 80, and an
            // a/an rule chosen by the leading digit is a bug factory the first time a value
            // changes. The sentence is built so it never needs one.
            clamped -> "Margin set to ${MarginValues.mmText(appliedHundredths)} mm instead of the " +
                "${MarginValues.mmText(requestedHundredths)} mm you asked for, because that is the " +
                "nearest margin the printer reports it can print."
            else -> ""
        }
}

/**
 * Spec 34.26: what a path can honestly do with a margin, as one answer for the screen.
 *
 * This exists so the picker's sentence and the value that is sent come from the same rule. A screen that
 * computes availability itself, and a payload that picks its own value, are two rules that agree until
 * one of them changes; then the screen describes a job that does not print.
 *
 * [canCarry] is false only where the path has no attribute channel at all (RAW, LPD, USB, Bluetooth).
 * [advertised] is the printer's own per-edge set, and it is what the control must be built from: the
 * values on every edge, with [MarginValues.defaultHundredths] as the default.
 *
 * [absentCollapsesToZero] is the path's own limit: true where the path cannot express the difference
 * between "the user chose no margin" and "the user chose zero". The Android framework path is the one
 * that matters there - PrintAttributes.Margins.NO_MARGINS is an explicit zero, not a missing value.
 */
data class MarginAvailability(
    val path: MarginPath,
    val canCarry: Boolean,
    val advertised: MarginValues?,
    val limitSource: MarginLimitSource?,
    val requestedHundredths: Int?,
    val appliedHundredths: Int?,
    val clamped: Boolean,
    val noteAr: String,
    val noteEn: String,
    val absentCollapsesToZero: Boolean
) {
    /** The whole-millimetre views the screen and the older callers read. Derived, never stored. */
    val requestedMm: Int? get() = requestedHundredths?.div(100)
    val appliedMm: Int? get() = appliedHundredths?.div(100)

    /**
     * The smallest margin the printer advertises on every edge, in whole millimetres rounded up: a
     * request at this value is never smaller than what the printer allows. Null when it advertised none.
     */
    val printerMinMarginMm: Int?
        get() = advertised?.defaultHundredths?.let { (it + 99) / 100 }

    /** The values a control filling all four edges may offer, ascending. Empty when none are shared. */
    val offeredHundredths: List<Int> get() = advertised?.offeredEverywhere.orEmpty()
}

/**
 * The margin rule, which lives in the engine. This is a seam and not an extension point: the only
 * implementation in the app is [fromBridge], and the only other one is a stub a test installs to say
 * what the engine answered. A Kotlin implementation of the rule itself is what this replaced - two
 * copies of one rule is how the app and the engine came to disagree about which values a printer allows.
 */
fun interface MarginRule {
    /** The engine's answer for one choice, or null when the engine could not be asked at all. */
    fun resolve(
        marginsJson: String,
        top: Int,
        bottom: Int,
        left: Int,
        right: Int
    ): RustNetBridge.MarginResolution?

    companion object {
        /** The engine's own rule, over the bridge. The only implementation that ships. */
        val fromBridge = MarginRule { marginsJson, top, bottom, left, right ->
            RustNetBridge.resolveMarginChoice(marginsJson, top, bottom, left, right)
        }
    }
}

object MarginPolicy {
    /**
     * The rule in use. A test substitutes a stub here; nothing in the app may assign a Kotlin
     * implementation of the rule, because there is not meant to be one.
     */
    internal var marginRule: MarginRule = MarginRule.fromBridge

    /**
     * Said when the engine could not be asked. A refusal and not a fallback: a margin that could not be
     * checked against the printer's own answer must not be sent, and there is no second rule to consult.
     */
    const val UNAVAILABLE_REFUSAL =
        "The printer's margin rule could not be asked, so no margin was sent."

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
        val wanted = requestedMm.coerceAtLeast(0) * 100
        return MarginChoice(wanted, wanted, MarginLimitSource.APP_CHOSEN, clamped = false)
    }

    /**
     * The IPP path. [advertised] is the printer's own per-edge set from media-*-margin-supported, and
     * [requestedHundredths] is the value the person chose, in hundredths of a millimetre.
     *
     * Null means the printer advertised no margin on every edge: nothing constrains the value, so it is
     * the app's choice rather than the printer's. A value the printer does not advertise on every edge
     * is moved to the nearest one it does, and both numbers are kept so the screen can say which.
     */
    fun resolveIpp(requestedHundredths: Int, advertised: MarginValues?): MarginChoice {
        val wanted = requestedHundredths.coerceAtLeast(0)
        if (advertised == null || !advertised.statedOnEveryEdge) {
            // Silence is not a refusal: the printer advertised nothing, so the number asked for is what
            // travels. This is the one case the engine is not asked about, because there is nothing to
            // ask it against.
            return MarginChoice(wanted, wanted, MarginLimitSource.APP_CHOSEN, clamped = false)
        }
        val answer = marginRule.resolve(
            marginsJson = advertised.jobSettingSupportJson(),
            top = wanted,
            bottom = wanted,
            left = wanted,
            right = wanted
        ) ?: return MarginChoice(
            wanted,
            wanted,
            MarginLimitSource.APP_CHOSEN,
            clamped = false,
            refusal = UNAVAILABLE_REFUSAL
        )
        if (answer.refusal.isNotEmpty()) {
            return MarginChoice(
                wanted,
                wanted,
                MarginLimitSource.APP_CHOSEN,
                clamped = false,
                refusal = answer.refusal
            )
        }
        return MarginChoice(
            requestedHundredths = wanted,
            // The top edge, for the callers that still show one number. appliedEdges is the truth.
            appliedHundredths = answer.top,
            limitSource = MarginLimitSource.PRINTER_ADVERTISED,
            clamped = answer.moved.isNotEmpty(),
            appliedEdges = mapOf(
                MarginValues.EDGE_TOP to answer.top,
                MarginValues.EDGE_BOTTOM to answer.bottom,
                MarginValues.EDGE_LEFT to answer.left,
                MarginValues.EDGE_RIGHT to answer.right
            ),
            movedEdges = answer.moved.map { it.edge },
            sentence = answer.sentence
        )
    }

    /** RAW, LPD, USB, Bluetooth: no attribute channel, so nothing is applied and nothing is claimed. */
    fun resolveBytesOnly(requestedMm: Int): MarginChoice =
        MarginChoice(requestedMm.coerceAtLeast(0) * 100, 0, MarginLimitSource.PATH_CANNOT_CARRY, clamped = false)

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
     * [requestedHundredths] null means the user has chosen nothing: nothing is claimed, nothing is
     * applied, and the sentence is the path's own note (or empty where the path can carry a margin and
     * the user simply has not asked for one).
     */
    fun describe(path: MarginPath, advertised: MarginValues?, requestedHundredths: Int?): MarginAvailability {
        val canCarry = path != MarginPath.BYTES_ONLY
        val collapses = path == MarginPath.ANDROID_PRINT_ATTRIBUTES || path == MarginPath.BYTES_ONLY
        if (requestedHundredths == null) {
            return MarginAvailability(
                path = path,
                canCarry = canCarry,
                advertised = advertised,
                limitSource = null,
                requestedHundredths = null,
                appliedHundredths = null,
                clamped = false,
                noteAr = noteFor(path),
                noteEn = noteForEn(path),
                absentCollapsesToZero = collapses
            )
        }
        val choice = when (path) {
            MarginPath.IPP -> resolveIpp(requestedHundredths, advertised)
            MarginPath.ANDROID_PRINT_ATTRIBUTES -> MarginChoice(
                requestedHundredths.coerceAtLeast(0),
                requestedHundredths.coerceAtLeast(0),
                MarginLimitSource.APP_CHOSEN,
                clamped = false
            )
            // Nothing is applied on a path with no attribute channel, and the number the person asked
            // for is kept as they asked it, in hundredths, so the note can say what was not applied.
            MarginPath.BYTES_ONLY -> MarginChoice(
                requestedHundredths.coerceAtLeast(0),
                0,
                MarginLimitSource.PATH_CANNOT_CARRY,
                clamped = false
            )
        }
        return MarginAvailability(
            path = path,
            canCarry = canCarry,
            advertised = advertised,
            limitSource = choice.limitSource,
            requestedHundredths = choice.requestedHundredths,
            appliedHundredths = choice.appliedHundredths,
            clamped = choice.clamped,
            noteAr = choice.noteAr,
            noteEn = choice.noteEn,
            absentCollapsesToZero = collapses
        )
    }
}
