package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.*

/** Rows 32.5/32.7: one settings snapshot drives the preview and compatibility findings. */
object DocumentPlanReview {
    fun build(settings: PrintSettings, caps: PrinterCaps, facts: DocumentFacts): Map<String, Any?> {
        val plan = PrintPlanBuilder.plan(settings, facts)
        val findings = PrintCompatibility.check(settings, caps, facts)
        return mapOf(
            "lines" to plan.lines.map { mapOf("label" to it.label, "value" to it.value, "chosen" to it.chosen) },
            "missing" to plan.missing,
            "impressions" to plan.impressions,
            "sheets" to plan.sheets,
            "findings" to findings.map { mapOf("code" to it.code, "message" to it.message, "fix" to it.fix, "blocking" to it.blocking) },
            // Missing settings are explicit in the sheet. Existing canonical
            // capability rules decide whether a printer-default choice is legal.
            "compatible" to findings.none { it.blocking }
        )
    }
}
