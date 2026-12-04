package com.mtolba.printerhubpro.repo

/**
 * 34.13: when a probe result freezes or releases a printer's queue. Pure. A probe that got no answer freezes; a probe
 * that got an answer releases only a freeze this rule set itself, so a freeze made by the user, or because a job's
 * outcome is unknown, is never undone by a successful ping. Written, not compiled, not run.
 */
object ProbeFreezeRules {
    const val REASON = "the printer stopped answering"
    const val CODE_UNREACHABLE = "PROBE_UNREACHABLE"
    const val CODE_ANSWERED_AGAIN = "PROBE_ANSWERED_AGAIN"

    enum class Action { FREEZE, UNFREEZE, NONE }

    fun decide(pingOk: Boolean, currentFreezeReason: String?): Action = when {
        !pingOk && currentFreezeReason == null -> Action.FREEZE
        pingOk && currentFreezeReason == REASON -> Action.UNFREEZE
        else -> Action.NONE
    }
}
