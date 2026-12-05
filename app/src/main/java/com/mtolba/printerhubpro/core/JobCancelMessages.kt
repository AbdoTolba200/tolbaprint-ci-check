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
     * @param reason           the raw cancel reason, used verbatim for non-IPP jobs.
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
            isIpp && cancelAttempted ->
                "أُلغي الإلغاء محليًا فقط؛ لم يؤكد الطابعة الإلغاء (قد تستمر الطباعة)."
            isIpp ->
                "أُلغي الإلغاء محليًا فقط (لا مقبض IPP لمتابعة الطباعة)."
            else ->
                reason.ifBlank { "أُلغي الإلغاء محليًا فقط." }
        }
    }
}
