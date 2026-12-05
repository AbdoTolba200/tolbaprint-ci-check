package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.PresetValidator

/**
 * Row 13.3 "Explain Printing Options": what each print option means on this printer, and what the
 * app does with the value the user picks.
 *
 * No model, no network, nothing to disable. Every answer comes from two things that already exist:
 * the capability strings the printer itself reported (the same [PrinterFacts] the decision layer
 * reads) and [PresetValidator], the validator that runs before a payload is built. So this
 * explanation cannot promise a value the print flow would quietly replace: it asks that validator
 * and reports its answer.
 *
 * Per value:
 *  - [State.UNCHANGED]: the app sends this value as it is.
 *  - [State.CHANGED]: the app would replace it; [Entry.sentAs] is what it would send instead.
 *  - [State.NOT_LISTED]: the printer reported sizes or modes and this one is not among them, so the
 *    app falls back to "let the printer decide" ([Entry.sentAs] is UNKNOWN). No size is invented.
 *  - [State.NOT_REPORTED]: the printer reported nothing for this setting. Nothing is claimed either
 *    way, and an empty list is never read as "supports everything".
 *  - [State.NOT_CHECKED]: the payload validator has no capability rule for this setting (quality),
 *    so the app cannot confirm it and says that instead of implying support.
 *
 * Finishing (staple, punch, bind) is not a per-printer question: the payload has no field for any of
 * them, so no printer can be asked. It is listed once, always, from [UnsupportedFinishing.Feature].
 */
object PrintOptionsGuide {

    const val KEY_PAPER_SIZE = "paperSize"
    const val KEY_PAPER_SOURCE = "paperSource"
    const val KEY_COLOR_MODE = "colorMode"
    const val KEY_DUPLEX_MODE = "duplexMode"
    const val KEY_QUALITY = "quality"

    /** The "let the printer decide" member of [PaperSize] and [PrintQuality]: a default, never a capability. */
    const val UNKNOWN = "UNKNOWN"

    enum class State(val key: String) {
        UNCHANGED("unchanged"),
        CHANGED("changed"),
        NOT_LISTED("notListed"),
        NOT_REPORTED("notReported"),
        NOT_CHECKED("notChecked")
    }

    /** One value of one option, and what the app does with it. [sentAs] equals [value] unless the state is CHANGED or NOT_LISTED. */
    data class Entry(val value: String, val state: State, val sentAs: String)

    data class Family(val key: String, val entries: List<Entry>)

    data class Guide(val families: List<Family>, val finishing: List<String>)

    /** The families the guide covers, in the order the setup screen shows them. */
    val FAMILY_KEYS: List<String> = listOf(KEY_PAPER_SIZE, KEY_PAPER_SOURCE, KEY_COLOR_MODE, KEY_DUPLEX_MODE, KEY_QUALITY)

    fun explain(facts: PrinterFacts): Guide = Guide(
        families = listOf(
            sizeFamily(facts),
            sourceFamily(facts),
            colorFamily(facts),
            duplexFamily(facts),
            qualityFamily()
        ),
        finishing = UnsupportedFinishing.Feature.entries.map { it.key }
    )

    // ---- families ----

    private fun sizeFamily(facts: PrinterFacts): Family {
        val supported = facts.supportedPaperSizes
        val entries = PaperSize.entries
            .filter { it.name != UNKNOWN }
            .map { size -> decide(supported, size.name) { validate(facts, paperSize = size.name).resolved.paperSize.name } }
        return Family(KEY_PAPER_SIZE, entries)
    }

    private fun sourceFamily(facts: PrinterFacts): Family {
        val supported = facts.supportedPaperSources
        val entries = PaperSource.entries
            .map { source -> decide(supported, source.name) { validate(facts, paperSource = source.name).resolved.paperSource.name } }
        return Family(KEY_PAPER_SOURCE, entries)
    }

    private fun colorFamily(facts: PrinterFacts): Family {
        val supported = facts.supportedColorModes
        val entries = ColorMode.entries
            .map { mode -> decide(supported, mode.name) { validate(facts, colorMode = mode.name).resolved.colorMode.name } }
        return Family(KEY_COLOR_MODE, entries)
    }

    private fun duplexFamily(facts: PrinterFacts): Family {
        val supported = facts.supportedDuplexModes
        val entries = DuplexMode.entries
            .map { mode -> decide(supported, mode.name) { validate(facts, duplexMode = mode.name).resolved.duplexMode.name } }
        return Family(KEY_DUPLEX_MODE, entries)
    }

    /**
     * Quality is listed but never claimed: the payload validator has no capability rule for it, so no
     * value can be checked against the printer. Saying "unchanged" for all of them would read as
     * support; the state says the app cannot tell.
     */
    private fun qualityFamily(): Family = Family(
        KEY_QUALITY,
        PrintQuality.entries
            .filter { it.name != UNKNOWN }
            .map { Entry(it.name, State.NOT_CHECKED, it.name) }
    )

    // ---- the one rule ----

    private fun decide(supported: String, requested: String, resolved: () -> String): Entry {
        if (supported.trim().isEmpty()) return Entry(requested, State.NOT_REPORTED, requested)
        val sent = resolved()
        return when (sent) {
            requested -> Entry(requested, State.UNCHANGED, sent)
            UNKNOWN -> Entry(requested, State.NOT_LISTED, sent)
            else -> Entry(requested, State.CHANGED, sent)
        }
    }

    /**
     * One candidate at a time, against the printer's own strings, through the payload validator. The
     * other fields carry plain defaults because only the field under test is read back.
     */
    private fun validate(
        facts: PrinterFacts,
        paperSize: String = PaperSize.A4.name,
        paperSource: String = PaperSource.AUTO.name,
        colorMode: String = ColorMode.MONO.name,
        duplexMode: String = DuplexMode.SIMPLEX.name
    ) = PresetValidator.validate(
        protocol = PrinterProtocol.AUTO.name,
        paperSource = paperSource,
        paperSize = paperSize,
        quality = PrintQuality.NORMAL.name,
        colorMode = colorMode,
        duplexMode = duplexMode,
        margins = "",
        supportedPaperSources = facts.supportedPaperSources,
        supportedPaperSizes = facts.supportedPaperSizes,
        supportedColorModes = facts.supportedColorModes,
        supportedDuplexModes = facts.supportedDuplexModes
    )
}
