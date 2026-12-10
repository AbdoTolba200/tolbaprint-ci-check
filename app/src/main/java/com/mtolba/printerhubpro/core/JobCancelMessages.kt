package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.protocolReportsJobState

/**
 * Builds the truthful Arabic user-facing message for a cancelled print job.
 * Pure and unit-testable: no Android, no I/O.
 *
 * The message must never claim a printer-side cancel that was not confirmed,
 * and must warn the user when printing may continue despite the local cancel.
 */
object JobCancelMessages {

    /**
     * @param printerConfirmed the printer acknowledged the IPP Cancel-Job (result.ok).
     * @param cancelAttempted  an IPP Cancel-Job was actually attempted (an IPP handle existed).
     * @param jobId            printer-side job-id when known (>0), otherwise anything <= 0.
     * @param protocolUsed     the job's recorded protocol (e.g. "IPP", "RAW", "LPD").
     * @param transport        the job's recorded transport (a JobTransport name), or null when not recorded.
     *                         An IPP name on a row carried over USB or Bluetooth is not an IPP job: nothing can
     *                         be confirmed on the printer for it.
     * @param reason           what the app told the printer (the IPP Cancel-Job message). It is NOT displayed:
     *                         the only value any caller supplies is the host's own English default, and this
     *                         sentence is read inside an Arabic row. A raw host string shown in the app's own
     *                         language is the defect this parameter used to cause - a cancelled USB job whose
     *                         explanation read "Cancelled by user" in the middle of an Arabic card.
     */
    fun build(
        printerConfirmed: Boolean,
        cancelAttempted: Boolean,
        jobId: Int,
        protocolUsed: String,
        transport: String?,
        reason: String
    ): String {
        // 34.1: the same rule the job map and the poller use. One definition, so this message cannot claim an
        // IPP outcome for a job that went over a cable.
        val isIpp = protocolReportsJobState(protocolUsed, transport)
        return when {
            printerConfirmed && jobId > 0 ->
                "أُلغيت المهمة على الطابعة عبر IPP (job-id=$jobId)."
            // The printer was asked and did not confirm. The job is cancelled here, not there, and that is
            // the fact the sentence has to carry - so it says the job was cancelled locally, not that the
            // cancellation was cancelled, which is what the previous wording said.
            isIpp && cancelAttempted ->
                "أُلغيت المهمة محليًا فقط؛ لم تؤكد الطابعة الإلغاء (قد تستمر الطباعة)."
            // No IPP handle: nothing was asked of the printer at all, so it can neither confirm nor refuse.
            isIpp ->
                "أُلغيت المهمة محليًا فقط؛ لا يوجد مقبض IPP لإلغائها على الطابعة، وقد تستمر الطباعة."
            // A cable, Bluetooth, RAW or LPD job has no printer-side cancel at all: the app stopped feeding
            // it and says so. The host's English reason is not shown; it stays in the journey log and in the
            // message the printer was given.
            else ->
                "أُلغيت المهمة محليًا فقط."
        }
    }
}
