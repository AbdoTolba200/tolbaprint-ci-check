package com.mtolba.printerhubpro.ai

import com.mtolba.printerhubpro.core.DiagnosticsEngine
import java.security.MessageDigest

class AiAuditLogger {

    fun logRequest(traceId: String, providerId: String, requestType: String, prompt: String) {
        DiagnosticsEngine.log(
            traceId = traceId,
            layer = "ai-audit",
            message = "AI request",
            data = mapOf(
                "provider" to providerId,
                "requestType" to requestType,
                "promptHash" to sha256(prompt),
                "promptLength" to prompt.length.toString()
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
                "error" to errorMessage.take(180)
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

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }.take(24)
    }
}
