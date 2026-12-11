package com.mtolba.printerhubpro.printing

/**
 * 11.5 / 11.6: the app refused this job itself, before anything reached the printer.
 *
 * Every refusal in this family is a decision the app made and can name: no protocol known, a paper
 * preflight it cannot pass, a secure-print requirement it cannot meet, a payload the transport cannot
 * carry, a rotation the format cannot express, an Office route nobody approved. None of them is a printer
 * failing, so none of them may become a FAILED row in the history - and until this type existed there was
 * no way to tell them from a real failure, because every one of them was thrown as a bare
 * IllegalStateException or IllegalArgumentException.
 *
 * [code] is the stable name the log line, the retry gate and the screen all use. It used to be kept off the
 * bridge, on the argument that a code arriving at a screen that had never seen it was worse than the sentence
 * it would replace. That argument was wrong in practice: the screen kept a hand-written list of the codes it
 * knew, every code missing from that list was worded as "the job may have printed", and a refusal the app had
 * made before opening a connection was reported to the person as a possible print. BridgeErrors.codeOf now
 * publishes the code, and print_refusal.dart words every code in this family; a code with no sentence there
 * is a defect that shows up as its own code on screen, not as a wrong claim about the printer.
 */
open class PrintRefused(val code: String, message: String) : IllegalStateException(message) {
    companion object {
        /** fallbackSequence found nothing this printer answers on. */
        const val NO_PROTOCOL_KNOWN = "NO_PROTOCOL_KNOWN"

        /** The printer reports a paper issue, or the chosen tray is empty. */
        const val PAPER_PREFLIGHT = "PAPER_PREFLIGHT"

        /** Secure print was asked for and the printer cannot do it over this transport. */
        const val SECURE_PRINT = "SECURE_PRINT"

        /** There was nothing to send. */
        const val PAYLOAD_EMPTY = "PAYLOAD_EMPTY"

        /** The bytes, times the framing repetitions, exceed this transport's cap. */
        const val PAYLOAD_TOO_LARGE = "PAYLOAD_TOO_LARGE"

        /** The requested rotation cannot be expressed in this format. */
        const val ROTATION = "ROTATION"
    }
}

/**
 * 11.9: the app could not read the document it was asked to send.
 *
 * This is the third sentence, and it is why it is not [PrintRefused]. A refusal is a decision the app made
 * about the job; a send failure is something that happened after bytes left. This is neither: the document
 * never became bytes, no printer was asked anything, and nothing was transmitted. Written as a plain
 * `error("Cannot read file")` it fell through the submit path's catch-all into registerFailure, which wrote
 * a FAILED row for a job that was never sent and read an IPP error code out of the app's own sentence.
 *
 * [KEY] is the stable name; the sentence a person reads is worded by the screen, as with every refusal key.
 * Published to the bridge for the same reason [PrintRefused] is: the screen has a sentence for this key, and
 * a key it never receives cannot be worded.
 */
class DocumentUnreadable : IllegalStateException(KEY) {
    companion object {
        /** The document could not be read at all: no bytes, so nothing to plan, send or record. */
        const val KEY = "DOCUMENT_UNREADABLE"
    }
}

/**
 * The submit door was handed a plan with no prepared document, so there was nothing to send.
 *
 * It was an IllegalStateException with an English sentence, and the sentence reached the confirm screen under
 * the bridge's GENERIC code - which is the code that screen words as "the job may have printed". So a job that
 * never existed was described to the person as one that might have printed. A refusal has to arrive as a code
 * the screen knows, which is why this is a type and why BridgeErrors maps it.
 *
 * [KEY] is the stable name the log line and the bridge use; the sentence a person reads is worded by the
 * screen from that key, as with every refusal on this road.
 */
class NoDocumentToSendRefused : IllegalStateException(KEY) {
    companion object {
        /** Nothing was prepared, so nothing was sent: the code the confirm screen words as nothing-sent. */
        const val KEY = "NO_DOCUMENT_TO_SEND"
    }
}

/**
 * The send was deferred, not refused: the job is still waiting on its hold, so nothing was attempted.
 *
 * This is deliberately not a [PrintRefused] and not any refusal: a refusal is the app saying no to the job, and a
 * deferral is the app saying not yet. It is thrown before the queue entry is touched, so the job stays PAUSED
 * where it is, and the person is told it is still waiting - not that something failed and not to try again.
 *
 * A failed Result would have been the wrong shape: to the screen a failed Result is a refused claim, and a
 * refused claim is what deletes an arrival hold. Deferring keeps the record the person made.
 */
class SendDeferredWhileHeld(val jobId: String) : IllegalStateException(KEY) {
    companion object {
        /** The stable name the bridge answers with; the sentence a person reads is worded by the screen. */
        const val KEY = "HOLD_STILL_WAITING"
    }
}

/**
 * 11.8: true when the app itself stopped this job and no printer was asked anything - a refusal, or a
 * document it could not read. Callers use it to choose the sentence the person reads, never to decide
 * whether a FAILED row is written: that is decided by type at the submit path's catches, at the site.
 */
fun Throwable?.isAppRefusal(): Boolean =
    this is PrintRefused || this is DocumentUnreadable || this is NoDocumentToSendRefused
