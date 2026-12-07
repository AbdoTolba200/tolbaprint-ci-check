package com.mtolba.printerhubpro.printing

import java.util.UUID

/**
 * 37.5: one correlation id for a print journey and one structured log line per transition, with
 * credentials and other sensitive values removed before the line exists.
 *
 * The journey is the chain the spec names: the Flutter selection, the MethodChannel call into
 * Kotlin, the repository and orchestrator, the transport (Rust or the Android print framework), and
 * the answer back to the screen. This builds the id and the line only. It does not log anything.
 */
object JourneyLog {

    enum class Step { UI_SELECTION, METHOD_CHANNEL, REPOSITORY, ORCHESTRATOR, TRANSPORT, UI_RESPONSE,
        /** 37.5: the job was refused before it was sent. A journey that stops has to say where. */
        REFUSAL }

    /** A new id that [TraceIdRules] accepts, so the same value can be a lookup key everywhere. */
    fun newCorrelationId(): String = "j-" + UUID.randomUUID().toString().replace("-", "")

    private val uriUserInfo = Regex("(?i)([a-z][a-z0-9+.-]*://)[^/\\s@]*@")
    private val secretPair = Regex(
        "(?i)\\b(password|passwd|pwd|pin|token|secret|api[_-]?key|authorization|cookie)\\b\\s*[=:]\\s*(?:bearer\\s+|basic\\s+)?[^\\s,;&]+"
    )

    /** Removes URI credentials and secret-looking key/value pairs. Everything else is kept as written. */
    fun redact(text: String): String =
        text.replace(uriUserInfo, "$1***@").replace(secretPair) { "${it.groupValues[1]}=***" }

    /**
     * One line for a transition, or null when [correlationId] is not a valid id: a line that cannot
     * be tied to its journey is not written under an invented one.
     */
    fun line(
        correlationId: String?,
        step: Step,
        outcome: String,
        printerId: String? = null,
        detail: String? = null
    ): String? {
        val id = TraceIdRules.accept(correlationId) ?: return null
        return buildString {
            append("journey=").append(id)
            append(" step=").append(step.name)
            append(" outcome=").append(redact(outcome).replace('\n', ' '))
            if (!printerId.isNullOrBlank()) append(" printer=").append(redact(printerId))
            if (!detail.isNullOrBlank()) append(" detail=").append(redact(detail).replace('\n', ' '))
        }
    }
}
