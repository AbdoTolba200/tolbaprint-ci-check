package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.ErrorTelemetryState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterOnlineState

/**
 * Row 13.3 "Explain Printer Status": the printer's own state, in plain words.
 *
 * No model and no network. Every line is one of the states the app already parsed from what the
 * printer reported, and the states that mean "nobody told us" (UNKNOWN, NOT_REPORTED, UNSUPPORTED)
 * stay their own answer: they are never folded into ready and never into a fault. The headline is
 * the one thing most worth knowing, chosen by a fixed order so the choice can be argued with.
 */
object PrinterStatusSummary {

    const val KEY_ONLINE = "online"
    const val KEY_PAPER = "paper"
    const val KEY_TONER = "toner"
    const val KEY_ERROR = "error"

    val LINE_KEYS: List<String> = listOf(KEY_ONLINE, KEY_PAPER, KEY_TONER, KEY_ERROR)

    enum class Headline(val key: String) {
        /** The app cannot reach it: every other reading is from the last time it answered. */
        OFFLINE("offline"),
        PAPER_JAMMED("paperJammed"),
        PAPER_EMPTY("paperEmpty"),
        TONER_EMPTY("tonerEmpty"),
        ERROR("error"),
        PAPER_LOW("paperLow"),
        TONER_LOW("tonerLow"),
        WARNING("warning"),
        DEGRADED("degraded"),
        READY("ready"),
        /** Reachable and nothing wrong, but at least one reading was not reported. */
        PARTLY_REPORTED("partlyReported"),
        /** Nothing at all is known about this printer right now. */
        UNKNOWN("unknown")
    }

    /** What the app parsed from the printer. Names come from the model enums, never free text. */
    data class StatusFacts(
        val online: PrinterOnlineState,
        val paper: PaperTelemetryState,
        val toner: ConsumableState,
        val error: ErrorTelemetryState
    )

    data class Line(val key: String, val state: String)

    data class Summary(val headline: String, val lines: List<Line>)

    fun explain(facts: StatusFacts): Summary = Summary(
        headline = headlineOf(facts).key,
        lines = listOf(
            Line(KEY_ONLINE, facts.online.name),
            Line(KEY_PAPER, facts.paper.name),
            Line(KEY_TONER, facts.toner.name),
            Line(KEY_ERROR, facts.error.name)
        )
    )

    /**
     * The one thing worth saying first.
     *
     * An unreachable printer comes first: every other reading then belongs to the last time it
     * answered, and saying "paper jammed" about a printer nobody has reached for an hour would be
     * presenting old news as now. Then the states that stop a job (a jam, an empty drawer, an empty
     * toner), then a reported error, then the states that still print (low paper, low toner, a
     * warning, low performance). A low supply outranks a warning on purpose: [PrinterDevice.errorState]
     * reads the printer's health text, where the word "low" parses as a warning, so a low drawer or
     * cartridge also arrives as a warning, and the specific supply line is the more precise answer.
     *
     * Only a printer that reported every reading and had nothing wrong
     * with any of them is [Headline.READY]; one missing reading makes it [Headline.PARTLY_REPORTED],
     * because "ready" would be a claim the app cannot back.
     */
    private fun headlineOf(f: StatusFacts): Headline = when {
        f.online == PrinterOnlineState.OFFLINE -> Headline.OFFLINE
        f.paper == PaperTelemetryState.JAMMED -> Headline.PAPER_JAMMED
        f.paper == PaperTelemetryState.EMPTY -> Headline.PAPER_EMPTY
        f.toner == ConsumableState.EMPTY -> Headline.TONER_EMPTY
        f.error == ErrorTelemetryState.ERROR -> Headline.ERROR
        f.paper == PaperTelemetryState.LOW -> Headline.PAPER_LOW
        f.toner == ConsumableState.LOW -> Headline.TONER_LOW
        f.error == ErrorTelemetryState.WARNING -> Headline.WARNING
        f.online == PrinterOnlineState.DEGRADED -> Headline.DEGRADED
        allReportedAndFine(f) -> Headline.READY
        reachable(f) -> Headline.PARTLY_REPORTED
        else -> Headline.UNKNOWN
    }

    private fun reachable(f: StatusFacts): Boolean =
        f.online == PrinterOnlineState.ONLINE || f.online == PrinterOnlineState.BUSY

    private fun allReportedAndFine(f: StatusFacts): Boolean =
        reachable(f) &&
            f.paper == PaperTelemetryState.READY &&
            f.toner == ConsumableState.OK &&
            f.error == ErrorTelemetryState.NONE
}
