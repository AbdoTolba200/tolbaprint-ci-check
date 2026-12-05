package com.mtolba.printerhubpro.brain

/**
 * Checks that do not need printer capabilities. Settings are always rejected here: they must go
 * through [PresetGate], which uses the print flow's own validators.
 */
object StructuralGate : SuggestionGate {
    private val SCAN_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")

    override fun validate(request: BrainRequest, result: BrainResult): BrainResult? {
        if (request.task != result.task) return null
        return when (result) {
            is BrainResult.ScanName -> result.takeIf { SCAN_NAME.matches(it.name) }
            is BrainResult.Fault -> result.takeIf { it.actions.isNotEmpty() && it.actions.size <= 3 }
            is BrainResult.Classification -> result
            // Settings are never accepted here: only a gate that runs the print validators may pass them.
            is BrainResult.Settings -> null
            // An ask is a question, not an answer to validate. Nothing to pass on, nothing to apply.
            is BrainResult.Ask -> null
        }
    }
}
