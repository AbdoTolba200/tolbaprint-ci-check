package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge

/**
 * Row 51.123: a Print-Job the printer itself refused, carrying the RFC 8011 status keyword it refused with.
 *
 * The send path already wrote that keyword into the failure text ("ipp=<decimal>:<keyword>", see
 * [IppFailureText]), but the text is a log line. It reached the bridge as a plain IllegalStateException,
 * [com.mtolba.printerhubpro.flutter.BridgeErrors] had no branch for it, so every refusal of this kind
 * arrived at the confirm screen as "the outcome is unconfirmed" - and the person was sent to check a
 * printer that had answered, and had said why.
 *
 * This type exists so the fact travels as a fact: the code the bridge sends, the keyword as a value the
 * screen words in its own language, and whether the refusal can have printed anything. It extends
 * IllegalStateException, so every catch that treated the old throw as one still does.
 *
 * [rejectedBeforePrint] reads the keyword's own family rather than guessing: RFC 8011 client-error-*
 * means the printer refused the request, so nothing was printed. server-error-* means the printer could
 * not carry the job out, and whether paper moved is not something this side can know - which is why that
 * family keeps the uncertain answer.
 */
class PrinterRejectedJob(
    val keyword: String,
    val statusCode: Int,
    message: String
) : IllegalStateException(message) {

    /** True when the printer refused the request itself: the one family that proves nothing printed. */
    val rejectedBeforePrint: Boolean
        get() = keyword.startsWith("client-error-")

    companion object {
        /**
         * The code this refusal travels under, from the type that owns the fact. The bridge maps the exception
         * to it and a multi-document run carries it on its summary, so the two cannot name it differently.
         */
        const val CODE = "PRINTER_REJECTED"

        /** 0x0400, client-error-bad-request: the lowest IPP status that is an error at all. */
        private const val FIRST_ERROR_STATUS = 0x0400

        /**
         * The typed refusal for [result], or null when this result is not a refusal the printer named.
         *
         * Null, never a guess: a result that failed without an IPP error status, or without a keyword,
         * keeps the plain exception - the bridge maps that to its generic code and the screen words it as
         * unconfirmed, which is the honest answer when the printer never said why.
         */
        fun of(result: RustNetBridge.IppOperationResult, message: String): PrinterRejectedJob? {
            if (result.ok) return null
            if (result.ippStatusCode < FIRST_ERROR_STATUS) return null
            val keyword = result.ippStatusText.trim()
            if (keyword.isEmpty()) return null
            return PrinterRejectedJob(keyword, result.ippStatusCode, message)
        }
    }
}
