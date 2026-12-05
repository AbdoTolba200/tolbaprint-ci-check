package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.JobStatus

/**
 * Spec 34.1 / 34.7: the two journal states that had no writer, applied from the printer's own status answer.
 *
 * PRINTING is written when the PRINTER says it is executing the job (IPP job-state 5 and 6), not when the
 * transport starts sending bytes. [CheckpointStage.PRINTING] means exactly the former, and writing it at
 * submit time would claim the printer is printing a job it has only accepted - the guess the stage table
 * exists to prevent.
 *
 * COMPLETED-CONFIRMED is written only when the answer is terminal, is a direct printer report
 * (truthfulEstimate false) and says completed or success. The journal requires [evidence] for the same
 * reason: a blank string is the same guess as no evidence at all.
 *
 * A blank [submissionKey] writes nothing, so a tracking record built before the key existed cannot move
 * some other job's checkpoint. Only IPP has a status channel: no RAW, LPD, USB or Bluetooth job can reach
 * either state from here, and those stay ACCEPTED, which is all the app actually knows about them.
 *
 * Returns true when this call changed the checkpoint.
 */
internal fun applyPrinterJournalEvidence(
    journal: JobCheckpointJournal,
    submissionKey: String,
    state: JobStatus,
    confirmedComplete: Boolean,
    evidence: String
): Boolean {
    if (submissionKey.isBlank()) return false
    var changed = false
    if (state == JobStatus.PRINTING) {
        changed = journal.markPrinting(submissionKey) || changed
    }
    if (confirmedComplete) {
        // 34.7: the printer reporting the job completed is evidence for every unit of the plan, not for a
        // page count read off a partial answer. Recorded before the stage so the checkpoint that says
        // COMPLETED is never one that still reads zero confirmed.
        recordJobConfirmed(journal, submissionKey)
        changed = journal.markCompletedConfirmed(submissionKey, evidence) || changed
    }
    return changed
}

/**
 * 34.2: records the pages of one copy as submitted, once a transport has written that copy.
 *
 * The plan decides what a unit is, so this reads it back from the checkpoint rather than taking a page
 * count from the transport: the two would drift, and a transport that guessed a different page count
 * would name pages the plan never had. No plan means no units, which is the honest answer for a job
 * whose page count nobody counted.
 *
 * Returns how many pages it recorded. Zero for a copy outside the plan, or for a job with no plan.
 */
internal fun recordSubmittedCopy(journal: JobCheckpointJournal, key: String, copyIndex: Int): Int {
    val plan = journal.progressOf(key) ?: return 0
    if (plan.pagesPerCopy <= 0 || copyIndex !in 1..plan.copies) return 0
    var recorded = 0
    for (page in 1..plan.pagesPerCopy) {
        if (journal.recordUnitSubmitted(key, copyIndex, page)) recorded++
    }
    return recorded
}

/**
 * 34.7: every unit of the plan is confirmed when the printer reports the job completed.
 *
 * The source is the printer's own terminal answer, so this claims no page the printer did not report
 * as done, and a job that only reached processing confirms nothing. The watermark is set by recording
 * the plan's last unit: the journal keeps the maximum, so one call moves it to the whole plan.
 *
 * A submission that sends several documents sends them in sequence, and a document whose send fails on
 * every protocol throws before the next one is attempted (printPreparedFiles and printFiles: the
 * `used ?: throw` after the protocol loop), so the submission aborts instead of skipping ahead. A later
 * document therefore cannot complete while an earlier one did not go out, and the last document's
 * completed answer is evidence for the whole submission's plan.
 *
 * Returns false, recording nothing, for a job with no plan.
 */
internal fun recordJobConfirmed(journal: JobCheckpointJournal, key: String): Boolean {
    val plan = journal.progressOf(key) ?: return false
    if (plan.copies <= 0 || plan.pagesPerCopy <= 0) return false
    // 34.7: a finished job reports three marks, not one. A unit the printer confirmed was necessarily sent and
    // accepted, so the two earlier marks rise to the plan's last unit too (each keeps its own maximum, so this never
    // lowers a mark). Without it a completed job read submitted 0 / accepted 0 / confirmed N whenever no transport
    // wrote per-copy marks. A job with no plan returned above and still reads zeros: nothing is invented.
    journal.recordUnitSubmitted(key, plan.copies, plan.pagesPerCopy)
    journal.recordUnitAccepted(key, plan.copies, plan.pagesPerCopy)
    return journal.recordUnitConfirmed(key, plan.copies, plan.pagesPerCopy)
}
