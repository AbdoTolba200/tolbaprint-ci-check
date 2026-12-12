package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.JobTransport
import com.mtolba.printerhubpro.model.carrierLabelAr
import com.mtolba.printerhubpro.model.carrierLabelNeutral

/**
 * The line a job row carries when the send finished, and the name of the line the screen words instead of it.
 *
 * This is one function because the sentence and its key have to be written in the same place: a key found anywhere
 * else - matched from the sentence's words, or added at the call site by whoever remembers - attaches to the wrong
 * sentence the first time a sentence is reworded, and the row then shows a line about something that did not happen.
 *
 * Three cases, and they say three different things:
 *
 *  - the printer accepted the job over IPP and its state is being checked (`job.acceptedOverIpp`, with the job-id);
 *  - the send was handed to the transport, and this protocol gives no completion signal from the printer
 *    (`job.handedToTransport`, with the carrier). The caveat is the part that matters: the line must not read as
 *    "printed";
 *  - the printer accepted it over IPP but returned no job-id, so completion cannot be verified
 *    (`job.acceptedWithoutHandle`). A third claim, and it says something neither of the others does: the job was
 *    taken, and whether it printed is not knowable from here.
 *
 * A substituted scaling mode appends its own sentence to the row's message. A keyed line replaces the whole line, so
 * in that case the key is withheld: a person reading the worded line would otherwise not be told the app sent a
 * different scaling mode than the one they asked for.
 */
object JobDeliveryMessage {

    /** A row's message, and the name of the line that words it. An empty key means the message is the whole line. */
    data class Line(val message: String, val messageKey: String = "", val messageParams: String = "")

    /**
     * @param awaitingPrinterConfirmation the printer returned a job-id and its state is polled for real.
     * @param ippJobId the printer-side job-id, meaningful only when [awaitingPrinterConfirmation].
     * @param ippAcceptedWithoutHandle the send spoke IPP and was accepted, but no job-id came back.
     * @param baseMessage the send path's own word for what it did - "Prepared file sent", "Text sent", "File sent".
     *   It stays in the stored sentence, which is the evidence; the keyed line replaces it on screen.
     * @param protocolUsed the protocol the send actually used.
     * @param transport what carried it.
     * @param planSentence the scaling ladder's own sentence, empty when no mode was substituted.
     */
    fun compose(
        awaitingPrinterConfirmation: Boolean,
        ippJobId: Int,
        ippAcceptedWithoutHandle: Boolean,
        baseMessage: String,
        protocolUsed: String,
        transport: JobTransport,
        planSentence: String
    ): Line {
        val line = when {
            // Verifiable printer acceptance: IPP job-id captured; reconciliation polls Get-Job-Attributes.
            awaitingPrinterConfirmation -> Line(
                message = "قبلت الطابعة المهمة عبر IPP (job-id=$ippJobId) وجارٍ التحقق من حالتها فعليًا.",
                messageKey = JobMessageKeys.ACCEPTED_OVER_IPP,
                messageParams = "{\"jobId\":\"$ippJobId\"}"
            )
            // Accepted over IPP with no handle to ask about: the job was taken, and whether it printed is not
            // knowable from here. A claim of its own, so it has its own name.
            ippAcceptedWithoutHandle -> Line(
                message = "قبلت الطابعة المهمة عبر IPP دون إرجاع job-id، لذا لا يمكن التحقق التلقائي من الاكتمال.",
                messageKey = JobMessageKeys.ACCEPTED_WITHOUT_HANDLE
            )
            // Transport delivery only. The caveat is not decoration: it is the difference between "sent" and
            // "printed", and the worded line has to keep it.
            else -> Line(
                message = "$baseMessage (تأكيد التسليم عبر المسار فقط؛ " +
                    "${carrierLabelAr(protocolUsed, transport)} لا يوفر إشارة اكتمال من الطابعة)",
                messageKey = JobMessageKeys.HANDED_TO_TRANSPORT,
                messageParams = "{\"carrier\":\"${carrierLabelNeutral(protocolUsed, transport)}\"}"
            )
        }
        if (planSentence.isBlank()) return line
        return line.copy(message = "${line.message} $planSentence", messageKey = "", messageParams = "")
    }
}
