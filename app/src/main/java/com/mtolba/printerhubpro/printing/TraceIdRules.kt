package com.mtolba.printerhubpro.printing

/**
 * Secure print ties a PIN to a request trace id supplied by the UI. The id is a lookup key, so it has
 * to be predictable: anything outside [A-Za-z0-9_-], empty, or longer than 64 characters is refused
 * rather than silently rewritten, because rewriting it would orphan the PIN the UI registered.
 */
object TraceIdRules {

    private val ALLOWED = Regex("^[A-Za-z0-9_-]{1,64}$")

    fun isValid(raw: String?): Boolean = raw != null && ALLOWED.matches(raw)

    /** Returns the id when usable, otherwise null: callers must decide, not coerce. */
    fun accept(raw: String?): String? = raw?.takeIf { isValid(it) }
}
