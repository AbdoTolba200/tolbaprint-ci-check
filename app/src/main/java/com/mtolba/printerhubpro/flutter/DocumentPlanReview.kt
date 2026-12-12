package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.*

/** Rows 32.5/32.7: one settings snapshot drives the preview and compatibility findings. */
object DocumentPlanReview {
    fun build(settings: PrintSettings, caps: PrinterCaps, facts: DocumentFacts): Map<String, Any?> {
        val plan = PrintPlanBuilder.plan(settings, facts)
        val findings = PrintCompatibility.check(settings, caps, facts)
        // 32.5: one rule decides both the sheet's verdict and the send's refusal, so a warning can never
        // read as a reason to refuse and every blocking finding is named rather than the first one.
        // The decision is the gate's; the shape the bridge carries is B0's vocabulary - a reason key plus a
        // flat param map (findingCount, then finding<i>Code and the values that code carries), so the message
        // layer reads machine values instead of splitting a string.
        val refusal = SubmitRefusalVocabulary.refusal(settings, caps, facts)
        // 51.69: the sentence that used to sit beside this key is gone. Dart reads reason+params now and words
        // the refusal from its own table, so a second Arabic sentence on the wire was a copy that could only
        // drift - and on an English screen it was the copy a person actually read. The send keeps a fallback:
        // FlutterFrontendActivity names the reason and every code when this map has no sentence to read.
        return mapOf(
            // 51.96: the line's code and the values its sentence names travel with it, so the screen can word
            // the line in its own language. label and value still travel: they are the host's own words, and
            // the card shows them only for a code this build does not know.
            "lines" to plan.lines.map {
                mapOf(
                    "code" to it.code,
                    "label" to it.label,
                    "value" to it.value,
                    "chosen" to it.chosen,
                    "params" to it.params
                )
            },
            "missing" to plan.missing,
            "impressions" to plan.impressions,
            "sheets" to plan.sheets,
            // 51.68: the screen composes each finding in its own language from the code and these parameters. The
            // host's own sentence rides along for the send path, which still speaks it; the card does not read it.
            "findings" to findings.map {
                mapOf(
                    "code" to it.code,
                    "message" to it.message,
                    "fix" to it.fix,
                    "blocking" to it.blocking,
                    "params" to it.params
                )
            },
            // The refusal the send answers with, or null when nothing blocking was found. A warning rides
            // in "findings" for the sheet and never reaches this line.
            "refusal" to refusal,
            // Missing settings are explicit in the sheet. Existing canonical
            // capability rules decide whether a printer-default choice is legal.
            "compatible" to (refusal == null)
        )
    }
}
