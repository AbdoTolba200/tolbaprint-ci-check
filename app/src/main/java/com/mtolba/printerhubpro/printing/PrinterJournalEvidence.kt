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
        changed = journal.markCompletedConfirmed(submissionKey, evidence) || changed
    }
    return changed
}
