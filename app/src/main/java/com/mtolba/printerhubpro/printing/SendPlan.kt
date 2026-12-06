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
    val needs: JobNeeds,
    /**
     * 30.2 stage B: whether the decision that accompanied this plan said the user had to confirm it.
     *
     * It is a claim the plan makes about itself, and the guard ORs it with the decision it recomputes.
     * That order matters: a stale claim can only make the guard stricter, never talk it out of a
     * refusal, which is what the row asks for.
     */
    val neededConfirmation: Boolean = false,
    /**
     * 30.2 stage B: whether a human's gesture submitted this exact plan.
     *
     * Every path that can reach the guard is downstream of a tap, and each one sets this where it
     * handles that tap: the Flutter confirm screen's print button, the Compose confirm screen, the
     * system print dialog's Print button, the recovery card's approval, reprint, and the text, file and
     * favourites sends. It travels on the plan rather than as an argument the caller remembers to pass
     * at send time, because a flag the UI has to remember is exactly what this row forbids.
     *
     * A path that does not set it is refused when the plan needed confirmation rather than sent. That is
     * the fail-closed direction: an automatic resend, a future programmatic path, or a caller that
     * simply forgot cannot put an unconfirmed plan on the wire.
     */
    val confirmed: Boolean = false
) {
    companion object {
        fun of(
            printerId: String,
            payload: PrintPayload,
            neededConfirmation: Boolean = false,
            confirmed: Boolean = false
        ): SendPlan = SendPlan(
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
            ),
            neededConfirmation = neededConfirmation,
            confirmed = confirmed
        )
    }
}
