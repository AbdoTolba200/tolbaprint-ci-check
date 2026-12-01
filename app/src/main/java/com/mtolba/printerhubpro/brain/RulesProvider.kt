package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality

/**
 * Level one. Always on, no model, no network, never throws for a valid request.
 *
 * Settings come from what the user did on this printer for this kind of file (frequency, newest
 * wins a tie), else from a fixed per-kind default. Printer facts (SmartAdvisor protocol and
 * readiness) are read from [PrinterFacts]; they are mapped from the device in BrainFacts.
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

        val d = defaultFor(kind, r.doc.pageCount, r.current)
            ?: return BrainResult.Settings(r.current, meta(0f, ReasonKey.NO_CHANGE))
        return BrainResult.Settings(d, meta(DEFAULT_CONFIDENCE, ReasonKey.DOC_TYPE_DEFAULT))
    }

    private fun defaultFor(kind: DocKind, pages: Int, current: SettingsChoice): SettingsChoice? {
        val base = current.copy(paperSize = PaperSize.A4, paperSource = PaperSource.AUTO)
        return when (kind) {
            DocKind.PHOTO -> base.copy(colorMode = ColorMode.COLOR, quality = PrintQuality.HIGH, duplexMode = DuplexMode.SIMPLEX)
            DocKind.TEXT_DOCUMENT -> base.copy(
                colorMode = ColorMode.MONO,
                quality = PrintQuality.NORMAL,
                duplexMode = if (pages >= LONG_DOC_PAGES) DuplexMode.DUPLEX_LONG else DuplexMode.SIMPLEX
            )
            DocKind.SPREADSHEET, DocKind.FORM, DocKind.RECEIPT ->
                base.copy(colorMode = ColorMode.MONO, quality = PrintQuality.NORMAL, duplexMode = DuplexMode.SIMPLEX)
            DocKind.SLIDES -> base.copy(colorMode = ColorMode.AUTO, quality = PrintQuality.NORMAL, duplexMode = DuplexMode.SIMPLEX)
            DocKind.ID_CARD -> base.copy(colorMode = ColorMode.COLOR, quality = PrintQuality.HIGH, duplexMode = DuplexMode.SIMPLEX)
            DocKind.OTHER -> null
        }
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
