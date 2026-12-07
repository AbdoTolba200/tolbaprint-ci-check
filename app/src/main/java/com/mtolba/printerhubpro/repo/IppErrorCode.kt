package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.nativecore.RustNetBridge

/**
 * 11.2 structured error code. Reads the IPP status keyword out of a failure text that contains
 * "ipp=<decimal status code>:<status text>". Only a real error keyword counts: the status code must be an error
 * (0x0400 and up) and the text must be an IPP error keyword (client-error-* or server-error-*). A bare number, a
 * free-text message, a successful status or nothing at all gives null. Pure. Written, not compiled, not run.
 */
object IppErrorCode {
    /**
     * The keyword, answered by the engine (native/printer_core/src/ipp.rs,
     * ipp_error_keyword_from_failure_text), or null when the text carries no real error.
     * The rule - an error status code AND an RFC 8011 keyword - lives there now; this object
     * used to parse the text itself, which made two answers to one question.
     */
    fun fromFailureText(text: String): String? =
        RustNetBridge.ippErrorKeyword(text).ifBlank { null }
}

