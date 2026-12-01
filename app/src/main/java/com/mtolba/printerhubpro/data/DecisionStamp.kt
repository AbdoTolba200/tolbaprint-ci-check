package com.mtolba.printerhubpro.data

/**
 * 7f: which recorded decision a submission belongs to. Pure, so the rule is tested instead of assumed.
 *
 * Update only. A submission never creates a decision: when nothing recorded matches, the print still goes
 * ahead, nothing is written, and the caller reports that no decision was recorded for it.
 */
object DecisionStamp {

    /** The fields the choice needs, without Room. */
    data class Candidate(
        val id: String,
        val printerId: String,
        val submissionKey: String?,
        val createdAt: Long
    )

    /**
     * The decision to link: one already carrying this exact submission key, else the newest unsubmitted
     * decision for the same printer, else null.
     *
     * A row that already carries a key is never chosen for a different submission, so one decision cannot
     * be linked twice and a replayed key cannot move an existing link.
     */
    fun choose(candidates: List<Candidate>, submissionKey: String, printerId: String): String? {
        if (submissionKey.isBlank() || printerId.isBlank()) return null
        val forPrinter = candidates.filter { it.printerId == printerId }
        forPrinter.firstOrNull { it.submissionKey != null && it.submissionKey == submissionKey }?.let { return it.id }
        return forPrinter.filter { it.submissionKey == null }.maxByOrNull { it.createdAt }?.id
    }
}
