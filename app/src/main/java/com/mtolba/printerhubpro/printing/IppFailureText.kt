package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge

/**
 * 11.2: the failure text the IPP send path writes, in one place.
 *
 * That text is the only carrier of the printer's IPP status keyword between the send and
 * [com.mtolba.printerhubpro.repo.IppErrorCode.fromFailureText], which reads it back for the job's error
 * code. So its shape is a contract, not a log line: "ipp=<decimal status code>:<status text>" inside the
 * bracket, and the status text is the RFC 8011 keyword the engine named.
 *
 * It used to be built by interpolation at every throw site. Nothing could drive the producer, so a change
 * to the prefix or to the keyword's field left every suite green while every failed job carried a null
 * code. One function, so the producer has a seam a test can call, and so the reader has one shape to match.
 */
object IppFailureText {

    /**
     * The Print-Job failure text. [outcome] and [error] are dropped from the bracket when null, which is
     * what the network-tool path does; the ipp field itself is never optional.
     */
    fun printJobFailed(
        result: RustNetBridge.IppOperationResult,
        outcome: String? = result.outcome,
        error: String? = result.error
    ): String = buildString {
        append("IPP Print-Job failed: ").append(result.reason)
        append(" [class=").append(result.classification)
        append(", http=").append(result.httpStatus)
        append(", ipp=").append(result.ippStatusCode).append(':').append(result.ippStatusText)
        if (outcome != null) append(", outcome=").append(outcome)
        if (error != null) append(", code=").append(error)
        append(']')
    }

    /** A per-copy fallback failure: the same ipp field, without outcome and code. */
    fun fallbackCopyFailed(copyIndex: Int, result: RustNetBridge.IppOperationResult): String =
        buildString {
            append("IPP fallback copy ").append(copyIndex).append(" failed: ").append(result.reason)
            append(" [class=").append(result.classification)
            append(", http=").append(result.httpStatus)
            append(", ipp=").append(result.ippStatusCode).append(':').append(result.ippStatusText)
            append(']')
        }
}
