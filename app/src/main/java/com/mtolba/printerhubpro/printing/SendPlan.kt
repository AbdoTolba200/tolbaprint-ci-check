package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload

/**
 * 30.2: what a submission is actually about to send, read from the payload and not from what the UI
 * remembered showing.
 *
 * The recheck used to need the needs recorded when the decision card was shown, kept in memory
 * ([ShownDecisionRegistry]); a decision shown before the process died had no entry, and the send went
 * out with a log line instead of a check. This value travels with the send, so the same recheck runs
 * after a restart, a retry from the queue, or a submission that never showed a card at all.
 */
data class SendPlan(
    val printerId: String,
    val tray: PaperSource,
    val duplex: Boolean,
    val color: Boolean,
    val needs: JobNeeds
) {
    companion object {
        fun of(printerId: String, payload: PrintPayload): SendPlan = SendPlan(
            printerId = printerId,
            tray = payload.paperSource,
            // AUTO is not a duplex request: the printer still chooses, so it must not read as a request that a
            // fresh SIMPLEX decision then contradicts.
            duplex = payload.duplexMode == DuplexMode.DUPLEX_LONG || payload.duplexMode == DuplexMode.DUPLEX_SHORT,
            // AUTO is not a colour request: it means the job left the choice to the printer, so the
            // recheck must not report a colour change against a decision that also said AUTO.
            color = payload.colorMode == ColorMode.COLOR,
            needs = JobNeeds(
                copies = payload.copies,
                colorContent = when (payload.colorMode) {
                    ColorMode.COLOR -> true
                    ColorMode.MONO -> false
                    ColorMode.AUTO -> null
                },
                wantsDuplex = payload.duplexMode == DuplexMode.DUPLEX_LONG || payload.duplexMode == DuplexMode.DUPLEX_SHORT,
                mediaSize = payload.paperSize.name,
                mediaType = payload.mediaType.trim()
                    .takeIf { it.isNotEmpty() && !it.equals("Auto", ignoreCase = true) },
                quality = payload.quality.name
            )
        )
    }
}
