package com.mtolba.printerhubpro.printing

/**
 * Spec §30.2 / row 30.10: the decision the user was shown, kept just long enough to check it
 * again before the pages go out.
 *
 * [PrintDecisionRevalidation.compare] needs the decision object itself, not a copy of its JSON:
 * it compares the tray, the duplex and colour intent, and the warning set the user read. So the
 * object is kept here, in memory, keyed by the decision record this process wrote when it showed
 * the choice.
 *
 * Memory only, deliberately, and the limit is stated rather than hidden: a decision recorded
 * before the process died has no entry here, and the caller says it could not re-check instead
 * of pretending the plan still holds. The record itself still carries what was decided and on
 * what inputs (needsJson / decisionJson) - that is what the decision trail is for.
 *
 * Bounded like the other in-memory maps in this app: the newest [maxEntries] are kept and the
 * oldest dropped. A decision nobody sent within a few prints is not one this will save.
 */
class ShownDecisionRegistry(private val maxEntries: Int = 8) {

    private data class Shown(val needs: JobNeeds, val decision: PrintDecision)

    private val byRecordId = LinkedHashMap<String, Shown>()

    fun remember(recordId: String, needs: JobNeeds, decision: PrintDecision) {
        if (recordId.isBlank()) return
        synchronized(byRecordId) {
            // Re-remembering the same record moves it to the newest position rather than
            // duplicating it: LinkedHashMap keeps insertion order, so removal first is what
            // makes the pruning below drop the right entry.
            byRecordId.remove(recordId)
            byRecordId[recordId] = Shown(needs, decision)
            while (byRecordId.size > maxEntries) {
                val eldest = byRecordId.keys.firstOrNull() ?: break
                byRecordId.remove(eldest)
            }
        }
    }

    /** The needs and the decision that were on screen for [recordId], or null if this process did not show it. */
    fun get(recordId: String?): Pair<JobNeeds, PrintDecision>? {
        val id = recordId?.takeIf { it.isNotBlank() } ?: return null
        return synchronized(byRecordId) { byRecordId[id]?.let { it.needs to it.decision } }
    }
}

/**
 * Thrown instead of sending when the plan the user approved no longer holds: the printer went
 * offline, lost its tray, or gained a warning that was not on the screen he tapped.
 *
 * The reasons are carried in his language, because the caller's job is to put them back in front
 * of him - not to report "print failed". The message is those reasons joined, so a caller that
 * only knows how to show a message still shows the true one.
 */
class PrintDecisionChangedException(
    val revalidation: Revalidation
) : IllegalStateException(
    "PRINT_DECISION_CHANGED: " +
        revalidation.changes.joinToString(" ") { it.textAr } +
        " لن تُرسل المهمة الآن. تحقّق من الطابعة ثم أعد المحاولة."
) {
    /**
     * The sentence a person reads: the reasons in his own language, without the code prefix the log line
     * carries. The verdict area of the undo-hold card shows this, so a refused job carries its reason
     * instead of "the job was not accepted" with nothing to act on - which is exactly what the screen said
     * at the refusal in gate run 48218091749 while the reason sat in this exception unread.
     */
    val userMessage: String
        get() = revalidation.changes.joinToString(" ") { it.textAr } +
            " لن تُرسل المهمة الآن. تحقّق من الطابعة ثم أعد المحاولة."

    /**
     * 51.71: the same reasons in English, for a screen that is speaking English.
     *
     * Empty when any change carries no English sentence: a half-translated reason is worse than the
     * app's own sentence for the code, which the card falls back to. The app's table cannot name the
     * tray that changed - only this exception knows it - so an English reader gets the real reason here
     * rather than a generic "something about the printer changed".
     */
    val userMessageEn: String
        get() {
            val parts = revalidation.changes.map { it.textEn.trim() }
            if (parts.isEmpty() || parts.any { it.isEmpty() }) return ""
            return parts.joinToString(" ")
        }
}
