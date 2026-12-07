package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.printing.PresetValidator

/**
 * Level one. Always on, no model, no network, never throws for a valid request.
 *
 * Settings come from what the user did on this printer for this kind of file (frequency, newest
 * wins a tie), else from a per-kind default kept inside the printer's confirmed capabilities
 * (spec 50.5). Printer facts (SmartAdvisor protocol and readiness) are read from [PrinterFacts];
 * they are mapped from the device in BrainFacts.
 */
class RulesProvider : DecisionProvider {
    override val source: BrainSource get() = BrainSource.RULES

    override suspend fun decide(request: BrainRequest, examples: List<MemoryExample>): BrainResult? =
        when (request) {
            is BrainRequest.SuggestSettings -> suggest(request)
            is BrainRequest.ExplainFault -> explain(request)
            is BrainRequest.ClassifyDocument -> classify(request)
            is BrainRequest.NameScan -> name(request)
        }

    private fun meta(confidence: Float, reason: ReasonKey) = BrainMeta(confidence, BrainSource.RULES, reason)

    private fun suggest(r: BrainRequest.SuggestSettings): BrainResult {
        val kind = r.doc.kindHint ?: kindOf(r.doc.format)
        val ok = r.history.filter { it.succeeded && it.kind == kind }
        val onPrinter = ok.filter { it.printerId == r.printer.id }
        val pool = when {
            onPrinter.size >= MIN_SAMPLES -> onPrinter
            ok.size >= MIN_SAMPLES -> ok
            else -> emptyList()
        }.sortedByDescending { it.atMillis }.take(MAX_SAMPLES)

        if (pool.isNotEmpty()) {
            val size = mostCommon(pool.map { it.choice.paperSize })
            val color = mostCommon(pool.map { it.choice.colorMode })
            val duplex = mostCommon(pool.map { it.choice.duplexMode })
            val quality = mostCommon(pool.map { it.choice.quality })
            val source = mostCommon(pool.map { it.choice.paperSource })
            val share = listOf(size.second, color.second, duplex.second, quality.second, source.second)
                .average().toFloat()
            val sample = minOf(1f, pool.size / FULL_CONFIDENCE_SAMPLES.toFloat())
            return BrainResult.Settings(
                SettingsChoice(size.first, color.first, duplex.first, quality.first, source.first, r.current.copies),
                meta((share * sample).coerceIn(0f, 1f), ReasonKey.FROM_RECENT_PRINTS)
            )
        }

        return defaultFor(kind, r.doc.pageCount, r.current, r.printer)
            ?: BrainResult.Settings(r.current, meta(0f, ReasonKey.NO_CHANGE))
    }

    /**
     * Spec 50.5: with no history, the per-kind default is derived from the printer's confirmed
     * capabilities, never asserted over them.
     *
     * A field the printer listed stays inside that list: a colour default on a mono-only printer
     * becomes MONO, a two-sided default on a printer that reports no two-sided mode becomes
     * SIMPLEX, and a paper size the printer does not list becomes [PaperSize.UNKNOWN], the print
     * flow's own "let the printer decide" value, so no concrete size is invented for it. The
     * printer's own reported default size is used instead when the printer lists it.
     *
     * A field the printer said nothing about (blank supported list) is left exactly as it is on the
     * screen. Nothing is claimed for a silent printer: no paper source becomes AUTO and no size
     * becomes A4 unless the printer's own lists say so. The reason is [ReasonKey.DOC_TYPE_DEFAULT]
     * when the per-kind default survived untouched and [ReasonKey.PRINTER_LIMITS] when a capability
     * changed a field.
     */
    private fun defaultFor(
        kind: DocKind,
        pages: Int,
        current: SettingsChoice,
        printer: PrinterFacts
    ): BrainResult.Settings? {
        val preferred = kindDefault(kind, pages, current) ?: return null
        val safe = safeFor(preferred, current, printer)
        val reason = if (safe == preferred) ReasonKey.DOC_TYPE_DEFAULT else ReasonKey.PRINTER_LIMITS
        return BrainResult.Settings(safe, meta(DEFAULT_CONFIDENCE, reason))
    }

    /** The per-kind default applied to what is on the screen. Printer facts are not consulted here. */
    private fun kindDefault(kind: DocKind, pages: Int, current: SettingsChoice): SettingsChoice? = when (kind) {
        DocKind.PHOTO -> current.copy(colorMode = ColorMode.COLOR, quality = PrintQuality.HIGH, duplexMode = DuplexMode.SIMPLEX)
        DocKind.TEXT_DOCUMENT -> current.copy(
            colorMode = ColorMode.MONO,
            quality = PrintQuality.NORMAL,
            duplexMode = if (pages >= LONG_DOC_PAGES) DuplexMode.DUPLEX_LONG else DuplexMode.SIMPLEX
        )
        DocKind.SPREADSHEET, DocKind.FORM, DocKind.RECEIPT ->
            current.copy(colorMode = ColorMode.MONO, quality = PrintQuality.NORMAL, duplexMode = DuplexMode.SIMPLEX)
        DocKind.SLIDES -> current.copy(colorMode = ColorMode.AUTO, quality = PrintQuality.NORMAL, duplexMode = DuplexMode.SIMPLEX)
        DocKind.ID_CARD -> current.copy(colorMode = ColorMode.COLOR, quality = PrintQuality.HIGH, duplexMode = DuplexMode.SIMPLEX)
        DocKind.OTHER -> null
    }

    /**
     * Keeps [preferred] inside the printer's confirmed capability lists. Matching is the print
     * flow's own [PresetValidator] matching, so "supported" means here what it means before a job
     * is sent, including raw IPP tokens such as iso_a4_210x297mm.
     */
    private fun safeFor(preferred: SettingsChoice, current: SettingsChoice, printer: PrinterFacts): SettingsChoice {
        val sizes = PresetValidator.supportedTokens(printer.supportedPaperSizes)
        val sources = PresetValidator.supportedTokens(printer.supportedPaperSources)
        val colors = PresetValidator.supportedTokens(printer.supportedColorModes)
        val duplexes = PresetValidator.supportedTokens(printer.supportedDuplexModes)
        val qualities = PresetValidator.supportedTokens(printer.supportedQualities)

        val paperSize = when {
            sizes.isEmpty() -> preferred.paperSize
            sizes.any { PresetValidator.matchesPaperSize(it, preferred.paperSize) } -> preferred.paperSize
            printer.defaultPaperSizeSource == DefaultPaperSizeSource.PRINTER_SAID ->
                reportedDefaultSize(printer.defaultPaperSize, sizes) ?: PaperSize.UNKNOWN
            else -> PaperSize.UNKNOWN
        }

        val paperSource = when {
            sources.isEmpty() -> preferred.paperSource
            sources.any { PresetValidator.matchesPaperSource(it, preferred.paperSource) } -> preferred.paperSource
            // R-PAPER-SOURCE: automatic is always physically safe, the printer picks a usable tray.
            else -> PaperSource.AUTO
        }

        val colorMode = when {
            colors.isEmpty() -> preferred.colorMode
            preferred.colorMode != ColorMode.COLOR -> preferred.colorMode
            colors.any { PresetValidator.matchesColorMode(it, ColorMode.COLOR) } -> ColorMode.COLOR
            colors.any { PresetValidator.matchesColorMode(it, ColorMode.MONO) } -> ColorMode.MONO
            // A list that names neither mode is not evidence of a mono printer: keep the screen value.
            else -> current.colorMode
        }

        val duplexMode = when {
            duplexes.isEmpty() -> preferred.duplexMode
            preferred.duplexMode != DuplexMode.DUPLEX_LONG && preferred.duplexMode != DuplexMode.DUPLEX_SHORT ->
                preferred.duplexMode
            duplexes.any {
                PresetValidator.matchesDuplexMode(it, DuplexMode.DUPLEX_LONG) ||
                    PresetValidator.matchesDuplexMode(it, DuplexMode.DUPLEX_SHORT)
            } -> preferred.duplexMode
            else -> DuplexMode.SIMPLEX
        }

        val quality = when {
            qualities.isEmpty() -> preferred.quality
            supportsQuality(qualities, preferred.quality) -> preferred.quality
            supportsQuality(qualities, current.quality) -> current.quality
            // Not named either way: let the printer's own default stand rather than guess a level.
            else -> PrintQuality.UNKNOWN
        }

        return preferred.copy(
            paperSize = paperSize,
            paperSource = paperSource,
            colorMode = colorMode,
            duplexMode = duplexMode,
            quality = quality
        )
    }

    /** The printer's own reported default media, when it is one the printer also lists. */
    private fun reportedDefaultSize(reported: String, sizes: List<String>): PaperSize? {
        if (reported.isBlank()) return null
        val size = PaperSize.entries.firstOrNull { PresetValidator.matchesPaperSize(reported, it) } ?: return null
        return if (sizes.any { PresetValidator.matchesPaperSize(it, size) }) size else null
    }

    /**
     * Quality has no capability rule in the print flow's own validator, so this is name equality
     * only. A printer that names its quality levels differently is not evidence either way, and the
     * caller keeps the value already on the screen.
     */
    private fun supportsQuality(tokens: List<String>, quality: PrintQuality): Boolean {
        if (quality == PrintQuality.UNKNOWN) return true
        return tokens.any { it.trim().equals(quality.name, ignoreCase = true) }
    }

    /** Values are newest first; the most frequent wins and a tie goes to the newest. Returns value and its share. */
    private fun <T> mostCommon(values: List<T>): Pair<T, Float> {
        val counts = LinkedHashMap<T, Int>()
        values.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        var best = values.first()
        var bestCount = 0
        for ((value, count) in counts) {
            if (count > bestCount) {
                best = value
                bestCount = count
            }
        }
        return best to bestCount / values.size.toFloat()
    }

    private fun explain(r: BrainRequest.ExplainFault): BrainResult {
        val actions = when (r.fault) {
            FaultCode.PRINTER_OFFLINE -> listOf(ActionKey.CHECK_POWER_AND_NETWORK, ActionKey.USE_ANOTHER_PRINTER)
            FaultCode.PAPER_EMPTY -> listOf(ActionKey.REFILL_PAPER, ActionKey.SWITCH_TRAY)
            FaultCode.PAPER_JAMMED -> listOf(ActionKey.CLEAR_JAM, ActionKey.RETRY_LATER)
            FaultCode.TONER_LOW -> listOf(ActionKey.REPLACE_TONER)
            FaultCode.TONER_EMPTY -> listOf(ActionKey.REPLACE_TONER, ActionKey.USE_ANOTHER_PRINTER)
            FaultCode.TRAY_MISMATCH -> listOf(ActionKey.SWITCH_TRAY, ActionKey.REFILL_PAPER)
            FaultCode.SLOW_RESPONSE -> listOf(ActionKey.RETRY_LATER, ActionKey.CHECK_POWER_AND_NETWORK)
            FaultCode.UNKNOWN -> listOf(ActionKey.RETRY_LATER)
        }
        val confidence = if (r.fault == FaultCode.UNKNOWN) 0.3f else 1f
        return BrainResult.Fault(r.fault, actions, meta(confidence, ReasonKey.RULE))
    }

    private fun classify(r: BrainRequest.ClassifyDocument): BrainResult {
        val kind = kindOf(r.doc.format)
        val confidence = when (r.doc.format) {
            FileFormat.IMAGE, FileFormat.XLSX, FileFormat.PPTX -> 0.8f
            FileFormat.DOCX, FileFormat.TEXT -> 0.7f
            FileFormat.PDF -> 0.5f
            FileFormat.OTHER -> 0f
        }
        return BrainResult.Classification(kind, meta(confidence, ReasonKey.RULE))
    }

    private fun name(r: BrainRequest.NameScan): BrainResult {
        val y = r.year.coerceIn(2000, 2999)
        val m = r.month.coerceIn(1, 12)
        val d = r.day.coerceIn(1, 31)
        val n = r.sequence.coerceIn(0, 999)
        val name = "Scan_%s_%04d-%02d-%02d_%03d".format(java.util.Locale.ROOT, r.kind.name.lowercase(java.util.Locale.ROOT), y, m, d, n)
        return BrainResult.ScanName(name, meta(1f, ReasonKey.RULE))
    }

    companion object {
        const val MIN_SAMPLES = 3
        const val MAX_SAMPLES = 30
        const val FULL_CONFIDENCE_SAMPLES = 6
        const val LONG_DOC_PAGES = 6
        const val DEFAULT_CONFIDENCE = 0.55f

        fun kindOf(format: FileFormat): DocKind = when (format) {
            FileFormat.IMAGE -> DocKind.PHOTO
            FileFormat.PDF, FileFormat.DOCX, FileFormat.TEXT -> DocKind.TEXT_DOCUMENT
            FileFormat.XLSX -> DocKind.SPREADSHEET
            FileFormat.PPTX -> DocKind.SLIDES
            FileFormat.OTHER -> DocKind.OTHER
        }
    }
}
