package com.mtolba.printerhubpro.printing

/**
 * Distinguishable submission-flow signals used across the print pipeline.
 *
 * Both extend [RuntimeException] (not IOException/ConnectException) so the protocol
 * fallback policy can never mistake them for a connect-stage failure that justifies
 * re-sending the document through another transport:
 *
 *  - [PrintJobCanceledSignal]: the user cancelled this job while data was still being
 *    pushed. The send loop throws it BEFORE pushing the next copy/chunk; the submission
 *    catch block records an honest CANCELED row instead of FAILED.
 *
 *  - [PrintOutcomeUncertainException]: the payload body reached the printer but the
 *    final response was lost (IPP outcome=uncertain, LPD final-ack timeout). The job
 *    may have printed, so automatic retry/resend is FORBIDDEN; the catch block records
 *    an Unknown/StatusUnavailable row and only an explicit user action may resubmit.
 */
open class PrintJobCanceledSignal(message: String) : RuntimeException(message)

/**
 * 50.13.a: the cancel that stopped a send after part of the job was already on the wire.
 *
 * It extends [PrintJobCanceledSignal] on purpose, so every catch that already treats a cancel as a cancel keeps
 * working - but it is its own type, because "the user cancelled" and "the user cancelled after 12,288 bytes had
 * gone to the printer" are not the same fact. The first means nothing printed; the second means a page may come
 * out, and the record must not read clean. The byte count travels with it so a screen or a log can say the number
 * rather than the shape of it.
 */
class PrintCanceledAfterDataSignal(
    val bytesWritten: Long,
    message: String
) : PrintJobCanceledSignal(message)

class PrintOutcomeUncertainException(message: String) : RuntimeException(message)
