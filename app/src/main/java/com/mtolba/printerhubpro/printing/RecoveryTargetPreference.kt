package com.mtolba.printerhubpro.printing

/**
 * 50.45: which printers a recovery plan may consider once the user has named one on the reroute card.
 *
 * The failure this exists to prevent is the one that puts his pages on the wrong machine. So a named printer
 * filters a candidate list down to that printer and nothing else: it is not moved to the front of the list, and a
 * printer that was not a candidate is never added. When the named printer is not among the candidates the result is
 * an empty list, the planner has nothing to target, and the plan comes back with no target plus the planner's own
 * NO_ALTERNATIVE reason - a refusal the card can show him, not a continuation somewhere he did not choose.
 *
 * [allows] is the same rule asked as a question, for the one candidate that is deliberately kept out of the
 * filtering: the original printer. It stays in the plan's candidates so its own failure is still recorded, and
 * [allows] is what stops it being chosen when he picked a different printer.
 *
 * The original printer gets no special treatment here: naming it leaves it as the one candidate, naming another
 * printer removes it, so the planner cannot quietly fall back to the original either.
 *
 * Generic over the candidate type and keyed by [printerId] so the rule can be tested without building printer
 * snapshots; PrintDecisionInputs.snapshot produces the real candidates.
 */
object RecoveryTargetPreference {

    fun <T> narrow(
        candidates: List<T>,
        preferredTargetPrinterId: String?,
        printerId: (T) -> String
    ): List<T> {
        val preferred = preferredTargetPrinterId?.trim().orEmpty()
        if (preferred.isEmpty()) return candidates
        return candidates.filter { printerId(it) == preferred }
    }

    /** True when this printer may be targeted: always, unless he named a different one. */
    fun allows(printerId: String, preferredTargetPrinterId: String?): Boolean {
        val preferred = preferredTargetPrinterId?.trim().orEmpty()
        return preferred.isEmpty() || printerId == preferred
    }
}
