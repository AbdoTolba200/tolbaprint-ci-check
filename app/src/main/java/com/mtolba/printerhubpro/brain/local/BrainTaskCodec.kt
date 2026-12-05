package com.mtolba.printerhubpro.brain.local

import com.mtolba.printerhubpro.brain.ActionKey
import com.mtolba.printerhubpro.brain.BrainMeta
import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.MemoryExample
import com.mtolba.printerhubpro.brain.PrinterFacts
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality

/**
 * Prompts, grammars and strict decoding for the three jobs the on-device model does with structured
 * input: SuggestSettings, ExplainFault, ClassifyDocument. NameScan is deliberately not a model job
 * (its answer is a file name, and the rules build it deterministically), so [encode] abstains on it.
 *
 * Everything the model can answer is an enum name taken from the app's own enums, forced by a
 * grammar, then checked again here. An answer that is not exactly one of those names is dropped.
 * Printer-reported strings are reduced to plain tokens before they enter a prompt, so a printer
 * cannot smuggle instructions into it. The router still runs every answer through its gate.
 */
class BrainTaskCodec(
    private val budgetMs: Long = 2300,
    private val maxPromptChars: Int = MAX_PROMPT_CHARS,
) : TaskCodec {

    override fun encode(request: BrainRequest, examples: List<MemoryExample>): LocalTask? {
        val job = when (request) {
            is BrainRequest.SuggestSettings -> Job("suggest_settings", SYSTEM_SETTINGS, SETTINGS_GRAMMAR, 64)
            is BrainRequest.ExplainFault -> Job("explain_fault", SYSTEM_FAULT, FAULT_GRAMMAR, 48)
            is BrainRequest.ClassifyDocument -> Job("classify_document", SYSTEM_CLASSIFY, CLASSIFY_GRAMMAR, 24)
            is BrainRequest.NameScan -> return null
        }
        val usable = examples.filter { it.request.task == request.task && matches(it.request, it.answer) }.take(MAX_EXAMPLES)
        var n = usable.size
        while (true) {
            val user = buildUser(request, usable.take(n))
            val prompt = JaisPrompt.build(job.system, user)
            if (prompt.length <= maxPromptChars) return LocalTask(job.kind, prompt, job.grammar, job.maxNewTokens, budgetMs)
            if (n == 0) return null
            n--
        }
    }

    override fun decode(request: BrainRequest, text: String): BrainResult? {
        val m = FlatJson.parse(text) ?: return null
        return when (request) {
            is BrainRequest.SuggestSettings -> decodeSettings(request.current, m, ReasonKey.DOC_TYPE_DEFAULT, LOCAL_CONFIDENCE)
            is BrainRequest.ExplainFault -> decodeFault(request, m)
            is BrainRequest.ClassifyDocument -> decodeClassification(m)
            is BrainRequest.NameScan -> null
        }
    }

    // ---- decoding -----------------------------------------------------------------------------

    private fun decodeFault(request: BrainRequest.ExplainFault, m: Map<String, Any>): BrainResult? {
        if (m.keys != setOf("actions")) return null
        @Suppress("UNCHECKED_CAST")
        val raw = m["actions"] as? List<String> ?: return null
        val actions = raw.map { enumOrNull<ActionKey>(it) ?: return null }.distinct()
        if (actions.isEmpty() || actions.size > MAX_ACTIONS) return null
        return BrainResult.Fault(request.fault, actions, BrainMeta(LOCAL_CONFIDENCE, BrainSource.LOCAL_MODEL, ReasonKey.RULE))
    }

    private fun decodeClassification(m: Map<String, Any>): BrainResult? {
        if (m.keys != setOf("kind")) return null
        val kind = enumOrNull<DocKind>(m["kind"] as? String ?: return null) ?: return null
        return BrainResult.Classification(kind, BrainMeta(CLASSIFY_CONFIDENCE, BrainSource.LOCAL_MODEL, ReasonKey.DOC_TYPE_DEFAULT))
    }

    // ---- prompts ------------------------------------------------------------------------------

    private fun buildUser(request: BrainRequest, examples: List<MemoryExample>): String {
        val sb = StringBuilder()
        if (examples.isNotEmpty()) {
            sb.append("Earlier answers the user accepted:\n")
            examples.forEachIndexed { i, ex ->
                sb.append("Example ").append(i + 1).append('\n')
                sb.append(inputBlock(ex.request)).append("answer: ").append(answerJson(ex.request, ex.answer)).append("\n\n")
            }
            sb.append("Now this one:\n")
        }
        sb.append(inputBlock(request)).append("answer:")
        return sb.toString()
    }

    internal fun inputBlock(request: BrainRequest): String = when (request) {
        is BrainRequest.SuggestSettings -> printerLine(request.printer) + docLine(request.doc) + currentLine(request.current)
        is BrainRequest.ExplainFault -> "fault: ${request.fault.name}\n" + printerLine(request.printer)
        is BrainRequest.ClassifyDocument -> docLine(request.doc)
        is BrainRequest.NameScan -> ""
    }

    private fun printerLine(p: PrinterFacts): String =
        "printer: online=${p.online.name} paperIssue=${p.paperIssue} lowToner=${p.lowToner} readiness=${p.readiness} " +
            "paperSizes=${tokens(p.supportedPaperSizes)} colorModes=${tokens(p.supportedColorModes)} " +
            "duplexModes=${tokens(p.supportedDuplexModes)} qualities=${tokens(p.supportedQualities)} " +
            "paperSources=${tokens(p.supportedPaperSources)}\n"

    private fun docLine(d: DocFacts): String =
        "document: format=${d.format.name} pages=${d.pageCount.coerceIn(0, 9999)} files=${d.fileCount.coerceIn(0, 999)}" +
            (d.kindHint?.let { " hint=${it.name}" } ?: "") + "\n"

    private fun currentLine(c: SettingsChoice): String =
        "current: paperSize=${c.paperSize.name} colorMode=${c.colorMode.name} duplexMode=${c.duplexMode.name} " +
            "quality=${c.quality.name} paperSource=${c.paperSource.name}\n"

    internal fun answerJson(request: BrainRequest, a: BrainResult): String = when {
        request is BrainRequest.SuggestSettings && a is BrainResult.Settings -> settingsJson(a.suggestion, withCopies = false)
        request is BrainRequest.ExplainFault && a is BrainResult.Fault ->
            "{\"actions\": [" + a.actions.joinToString(", ") { "\"${it.name}\"" } + "]}"
        request is BrainRequest.ClassifyDocument && a is BrainResult.Classification -> "{\"kind\": \"${a.kind.name}\"}"
        else -> "{}"
    }

    private fun matches(req: BrainRequest, ans: BrainResult) =
        (req is BrainRequest.SuggestSettings && ans is BrainResult.Settings) ||
            (req is BrainRequest.ExplainFault && ans is BrainResult.Fault && ans.actions.isNotEmpty()) ||
            (req is BrainRequest.ClassifyDocument && ans is BrainResult.Classification)

    private class Job(val kind: String, val system: String, val grammar: String, val maxNewTokens: Int)

    companion object {
        const val MAX_EXAMPLES = 4
        const val MAX_ACTIONS = 3
        const val MAX_PROMPT_CHARS = 5000

        /** Tunable start values. A 0.9B model's own certainty is not trusted, so confidence is fixed per job. */
        const val LOCAL_CONFIDENCE = 0.7f
        const val CLASSIFY_CONFIDENCE = 0.6f

        private val TOKEN = Regex("[A-Za-z0-9_]{1,24}")

        /** Printer-reported capability strings become at most 12 plain tokens. Anything else is dropped. */
        internal fun tokens(raw: String): String =
            TOKEN.findAll(raw).map { it.value }.take(12).joinToString(",").ifEmpty { "unknown" }

        internal inline fun <reified E : Enum<E>> enumOrNull(name: String): E? =
            enumValues<E>().firstOrNull { it.name == name }

        private fun names(values: Array<out Enum<*>>) = values.map { it.name }

        internal fun settingsJson(c: SettingsChoice, withCopies: Boolean): String =
            "{\"paperSize\": \"${c.paperSize.name}\", \"colorMode\": \"${c.colorMode.name}\", " +
                "\"duplexMode\": \"${c.duplexMode.name}\", \"quality\": \"${c.quality.name}\", " +
                "\"paperSource\": \"${c.paperSource.name}\"" + (if (withCopies) ", \"copies\": ${c.copies}" else "") + "}"

        private fun settingsFields(withCopies: Boolean): Array<Gbnf.Field> {
            val base = mutableListOf<Gbnf.Field>(
                Gbnf.Choice("paperSize", names(PaperSize.values())),
                Gbnf.Choice("colorMode", names(ColorMode.values())),
                Gbnf.Choice("duplexMode", names(DuplexMode.values())),
                Gbnf.Choice("quality", names(PrintQuality.values())),
                Gbnf.Choice("paperSource", names(PaperSource.values())),
            )
            if (withCopies) base.add(Gbnf.SmallInt("copies"))
            return base.toTypedArray()
        }

        internal val SETTINGS_GRAMMAR: String = Gbnf.obj(*settingsFields(false))
        internal val SETTINGS_WITH_COPIES_GRAMMAR: String = Gbnf.obj(*settingsFields(true))

        /**
         * The text job's grammar: the six settings plus an optional trailing `,"ask":true`. Only
         * LocalTextInterpreter uses it. The structured settings job keeps [SETTINGS_GRAMMAR], because
         * the model was not trained to ask on that prompt.
         */
        internal val SETTINGS_WITH_COPIES_ASK_GRAMMAR: String =
            Gbnf.obj(*settingsFields(true), Gbnf.OptionalTrue("ask"))
        internal val FAULT_GRAMMAR: String =
            Gbnf.obj(Gbnf.Choices("actions", names(ActionKey.values()), MAX_ACTIONS))
        internal val CLASSIFY_GRAMMAR: String = Gbnf.obj(Gbnf.Choice("kind", names(DocKind.values())))

        private const val SYSTEM_SETTINGS =
            "You choose print settings for a document. Reply with one JSON object only. " +
                "Use only values from the allowed lists. Prefer settings the printer supports. " +
                "Keep a current value unless the document clearly needs a different one."
        private const val SYSTEM_FAULT =
            "You pick the next steps for a printer problem, most useful first, at most 3. " +
                "Reply with one JSON object only."
        private const val SYSTEM_CLASSIFY =
            "You decide what kind of document a file is from its format and size. Reply with one JSON object only."

        /**
         * The text job: the settings keys, optionally followed by `"ask": true`. With ask the answer is a
         * question, never a change, so it is returned as [BrainResult.Ask] even when the settings equal
         * [current] (which is how the model normally asks). Without ask this is exactly [decodeSettings].
         * Any other key, or ask with any value but true, is null.
         */
        internal fun decodeSettingsOrAsk(
            current: SettingsChoice,
            m: Map<String, Any>,
            reason: ReasonKey,
            confidence: Float,
            allowCopies: Boolean,
        ): BrainResult? {
            if (!m.containsKey("ask")) return decodeSettings(current, m, reason, confidence, allowCopies)
            if (m["ask"] != true) return null
            val choice = readChoice(current, m - "ask", allowCopies) ?: return null
            return BrainResult.Ask(
                current = current,
                proposed = choice.takeIf { it != current },
                meta = BrainMeta(confidence, BrainSource.LOCAL_MODEL, reason),
            )
        }

        private fun readChoice(current: SettingsChoice, m: Map<String, Any>, allowCopies: Boolean): SettingsChoice? {
            val keys = mutableSetOf("paperSize", "colorMode", "duplexMode", "quality", "paperSource")
            if (allowCopies) keys.add("copies")
            if (m.keys != keys) return null
            return SettingsChoice(
                paperSize = enumOrNull<PaperSize>(m["paperSize"] as? String ?: return null) ?: return null,
                colorMode = enumOrNull<ColorMode>(m["colorMode"] as? String ?: return null) ?: return null,
                duplexMode = enumOrNull<DuplexMode>(m["duplexMode"] as? String ?: return null) ?: return null,
                quality = enumOrNull<PrintQuality>(m["quality"] as? String ?: return null) ?: return null,
                paperSource = enumOrNull<PaperSource>(m["paperSource"] as? String ?: return null) ?: return null,
                copies = if (allowCopies) ((m["copies"] as? Int)?.takeIf { it in 1..99 } ?: return null) else current.copies,
            )
        }

        /**
         * Reads a settings answer. Shared with the free-text reader. [m] must hold exactly the five settings keys
         * (plus "copies" only when [allowCopies]). Returns null for anything else, including an answer
         * that changes nothing.
         */
        internal fun decodeSettings(
            current: SettingsChoice,
            m: Map<String, Any>,
            reason: ReasonKey,
            confidence: Float,
            allowCopies: Boolean = false,
        ): BrainResult.Settings? {
            val choice = readChoice(current, m, allowCopies) ?: return null
            if (choice == current) return null
            return BrainResult.Settings(choice, BrainMeta(confidence, BrainSource.LOCAL_MODEL, reason))
        }
    }
}
