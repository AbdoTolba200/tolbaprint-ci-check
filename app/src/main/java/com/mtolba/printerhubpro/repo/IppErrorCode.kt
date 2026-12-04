package com.mtolba.printerhubpro.repo

/**
 * 11.2 structured error code. Reads the IPP status keyword out of a failure text that contains
 * "ipp=<decimal status code>:<status text>". Only a real error keyword counts: the status code must be an error
 * (0x0400 and up) and the text must be an IPP error keyword (client-error-* or server-error-*). A bare number, a
 * free-text message, a successful status or nothing at all gives null. Pure. Written, not compiled, not run.
 */
object IppErrorCode {
    private val field = Regex("ipp=(-?\\d+):([^,\\]\\s]*)")
    private val keyword = Regex("^(client-error|server-error)-[a-z0-9]+(-[a-z0-9]+)*$")

    fun fromFailureText(text: String): String? {
        for (m in field.findAll(text)) {
            val code = m.groupValues[1].toIntOrNull() ?: continue
            val word = m.groupValues[2].trim().lowercase()
            if (code >= 0x0400 && keyword.matches(word)) return word
        }
        return null
    }
}
