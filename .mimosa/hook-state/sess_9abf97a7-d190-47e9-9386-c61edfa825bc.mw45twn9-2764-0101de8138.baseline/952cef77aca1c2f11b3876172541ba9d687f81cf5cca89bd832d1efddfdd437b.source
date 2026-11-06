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
class PrintJobCanceledSignal(message: String) : RuntimeException(message)

class PrintOutcomeUncertainException(message: String) : RuntimeException(message)
