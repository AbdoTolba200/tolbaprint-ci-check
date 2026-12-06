package com.mtolba.printerhubpro.data

/**
 * 7f: which recorded decision a submission belongs to. Pure, so the rule is tested instead of assumed.
 *
 * Update only. A submission never creates a decision: when nothing recorded matches, the print still goes
 * ahead, nothing is written, and the caller reports that no decision was recorded for it.
 *
 * 7f9: when the caller can name the decision it approved (the id `recordPrintDecision` returned), that id is
 * stamped directly and none of this is consulted. What follows is the fallback for callers that cannot say,
 * and it refuses to guess past [MAX_GUESS_AGE_MS].
 */
object DecisionStamp {

    /**
     * 7f9: how old a decision may be and still be linked by guessing. A print submitted long after the
     * decision was recorded is not the print that decision was made for, and linking them would put a wrong
     * reason in the history. Ten minutes is longer than any confirm dialog and short enough that an
     * unrelated print cannot pick up yesterday's decision.
     */
    const val MAX_GUESS_AGE_MS: Long = 10 * 60 * 1000L

    /** The fields the choice needs, without Room. */
    data class Candidate(
        val id: String,
        /** 38.15: null when the decision chose no printer, which is a real state and not an empty id. */
        val printerId: String?,
        val submissionKey: String?,
        val createdAt: Long
    )

    /** The decision to link, and whether it was found by its key or guessed from recency. */
    data class Choice(val id: String, val guessed: Boolean)

    /**
     * The decision to link: one already carrying this exact submission key, else the newest unsubmitted
     * decision for the same printer recorded within [maxGuessAgeMs], else null.
     *
     * A row that already carries a key is never chosen for a different submission, so one decision cannot
     * be linked twice and a replayed key cannot move an existing link. The age cap applies to the guess
     * only: a row that already carries this key is the right row however old it is.
     *
     * [Choice.guessed] is true for the recency fallback alone, so the caller can log that it did not know
     * which decision this submission belonged to.
     */
    fun choose(
        candidates: List<Candidate>,
        submissionKey: String,
        printerId: String,
        nowMs: Long,
        maxGuessAgeMs: Long = MAX_GUESS_AGE_MS
    ): Choice? {
        if (submissionKey.isBlank() || printerId.isBlank()) return null
        val forPrinter = candidates.filter { it.printerId == printerId }
        forPrinter.firstOrNull { it.submissionKey != null && it.submissionKey == submissionKey }
            ?.let { return Choice(it.id, guessed = false) }
        val oldestAllowed = nowMs - maxGuessAgeMs
        val newestOpen = forPrinter
            .filter { it.submissionKey == null && it.createdAt >= oldestAllowed }
            .maxByOrNull { it.createdAt }
            ?: return null
        return Choice(newestOpen.id, guessed = true)
    }
}
