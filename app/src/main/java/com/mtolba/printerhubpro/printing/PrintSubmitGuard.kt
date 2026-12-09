package com.mtolba.printerhubpro.printing

/**
 * Row 32.5: the one decision that turns compatibility findings into "send" or "refuse".
 *
 * It lives here, pure and free of Android types, because the send handler cannot be reached from a JVM
 * test and the rule inside it could only be checked by reading its source. A rule read from source is
 * not a witness: it stays true while the code around it stops calling it.
 *
 * What this does NOT prove, and the row's note must say so: that the send path calls it. Nothing in
 * `submitPrintPlan` builds [PrintSettings], [PrinterCaps] or [DocumentFacts] today, so the call is
 * wiring work rather than a one-line insertion, and until an instrumented submit carrying a blocking
 * finding is watched refusing, the row stays open with this gate named as partial progress.
 */
object PrintSubmitGuard {

    /**
     * The refusal a send must answer with, or null when nothing blocking was found.
     *
     * Warnings never stop a send. Only [Incompatibility.blocking] does, which is what keeps a
     * low-toner warning from turning into a refused job.
     */
    fun refusal(findings: List<Incompatibility>): String? {
        val blocking = findings.filter { it.blocking }
        if (blocking.isEmpty()) return null
        val detail = blocking.joinToString(" | ") { finding ->
            val fix = finding.fix.trim()
            if (fix.isEmpty()) "${finding.code}: ${finding.message.trim()}"
            else "${finding.code}: ${finding.message.trim()} $fix"
        }
        return "PLAN_INCOMPATIBLE: $detail"
    }

    /** The same decision from the three inputs the review is built on, so a caller need not build the list. */
    fun refusal(settings: PrintSettings, caps: PrinterCaps, facts: DocumentFacts): String? =
        refusal(PrintCompatibility.check(settings, caps, facts))
}
