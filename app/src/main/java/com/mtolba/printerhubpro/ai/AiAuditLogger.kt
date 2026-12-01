package com.mtolba.printerhubpro.ai

import com.mtolba.printerhubpro.core.DiagnosticsEngine

class AiAuditLogger {

    // Privacy rule: prompts and responses are never written here, not even as a hash
    // or a length. A hash of a short structured prompt can be guessed by trying values.
    fun logRequest(traceId: String, providerId: String, requestType: String) {
        DiagnosticsEngine.log(
            traceId = traceId,
            layer = "ai-audit",
            message = "AI request",
            data = mapOf(
                "provider" to providerId,
                "requestType" to requestType
            )
        )
    }

    fun logCompletion(
        traceId: String,
        providerId: String,
        requestType: String,
        ok: Boolean,
        latencyMs: Long,
        statusCode: Int,
        errorMessage: String
    ) {
        DiagnosticsEngine.log(
            traceId = traceId,
            layer = "ai-audit",
            message = "AI completion",
            data = mapOf(
                "provider" to providerId,
                "requestType" to requestType,
                "ok" to ok.toString(),
                "latencyMs" to latencyMs.toString(),
                "statusCode" to statusCode.toString(),
                "failed" to errorKind(ok, statusCode)
            )
        )
    }

    fun logAvailability(traceId: String, availability: AiAvailabilitySnapshot) {
        DiagnosticsEngine.log(
            traceId = traceId,
            layer = "ai-audit",
            message = "AI availability",
            data = mapOf(
                "enabled" to availability.enabled.toString(),
                "optedIn" to availability.optedIn.toString(),
                "provider" to availability.providerId,
                "hasApiKey" to availability.hasApiKey.toString(),
                "healthy" to availability.healthy.toString(),
                "available" to availability.available.toString(),
                "reason" to availability.reason.take(160)
            )
        )
    }

    // Provider error bodies can echo request data, so only a coarse class is logged.
    private fun errorKind(ok: Boolean, statusCode: Int): String = when {
        ok -> "none"
        statusCode == 401 || statusCode == 403 -> "auth"
        statusCode == 429 -> "rate_limited"
        statusCode in 500..599 -> "provider_error"
        statusCode in 400..499 -> "rejected"
        else -> "network_or_other"
    }
}
