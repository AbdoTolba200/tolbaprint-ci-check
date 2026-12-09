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
 * [code] is the stable name the log line and the retry gate use. It is deliberately not published to the
 * bridge: BridgeErrors.codeOf maps only the types the screens already know, and a code arriving at a screen
 * that has never seen it is a worse defect than the sentence it would replace. The sentence still travels
 * in the message, exactly as before, so what the person reads does not change.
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
