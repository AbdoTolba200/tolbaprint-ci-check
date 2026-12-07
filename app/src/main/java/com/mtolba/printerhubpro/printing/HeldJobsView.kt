package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge

/**
 * 43.2: what the held-jobs screen may say, built from the printer's own Get-Jobs answer.
 *
 * Four states, and none of them is an empty list standing in for a question that failed:
 *  - COULD_NOT_ASK: the printer did not answer. [View.reason] carries the printer's own words where
 *    it gave any, so the screen repeats them instead of inventing "nothing is waiting".
 *  - NOT_DECLARED: the printer never said it holds jobs. A printer that does not hold can never
 *    produce a held job, so the screen says that once instead of showing an empty list forever.
 *  - NONE: the printer answered and is holding nothing right now.
 *  - ROWS: the held jobs, lowest job id first.
 *
 * Pure, so the filter is testable without a printer. Written, not compiled, not run.
 */
object HeldJobsView {
    enum class State { COULD_NOT_ASK, NOT_DECLARED, NONE, ROWS }

    data class Row(
        val jobId: Int,
        val jobName: String,
        val user: String,
        val holdUntil: String,
        val reasons: List<String>,
        val sizeKOctets: Int
    )

    data class View(val state: State, val rows: List<Row>, val reason: String)

    /**
     * The state of a job waiting at the printer is "pending-held" (RFC 8011 job-state 4, named by
     * job_state_name in the Rust engine). It is NOT "held": a filter on "held" matches nothing on
     * any printer, so the screen would sit empty forever and look like a printer holding nothing.
     * "processing-stopped" is a job the printer stopped, not one the user held, so it is not offered
     * here as releasable.
     */
    const val HELD_STATE = "pending-held"

    fun from(answer: RustNetBridge.HeldJobsResult?, printerDeclaresHold: Boolean?): View {
        if (answer != null) {
            if (!answer.ok) {
                return View(State.COULD_NOT_ASK, emptyList(), answer.reason.ifBlank { answer.error })
            }
            val rows = answer.jobs
                .filter { it.jobState.equals(HELD_STATE, ignoreCase = true) }
                .sortedBy { it.jobId }
                .map { Row(it.jobId, it.jobName, it.user, it.jobHoldUntil, it.jobStateReasons, it.sizeKOctets) }
            return View(if (rows.isEmpty()) State.NONE else State.ROWS, rows, "")
        }
        return View(
            if (printerDeclaresHold == false) State.NOT_DECLARED else State.COULD_NOT_ASK,
            emptyList(),
            ""
        )
    }
}
