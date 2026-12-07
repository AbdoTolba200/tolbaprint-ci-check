package com.mtolba.printerhubpro.ai

import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.carriedProtocolOrEmpty
import com.mtolba.printerhubpro.model.PrinterDevice
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

enum class AiFactClass {
    CONFIRMED,
    INFERRED,
    UNKNOWN
}

data class AiFact(
    val key: String,
    val value: String,
    val classification: AiFactClass,
    val source: String
)

data class PrinterIdentitySnapshot(
    val printerId: String,
    val name: String,
    val vendor: String,
    val model: String,
    val family: String,
    val endpointHost: String,
    val endpointPort: Int,
    val endpointPath: String,
    val endpointClass: String,
    val protocolGuess: String,
    /**
     * The printer's hostname, mDNS name and resolved address as exact strings. Never serialized:
     * [AiPromptBuilder] replaces every occurrence before a prompt leaves the device, which needs
     * no heuristic because these are names we can state exactly.
     */
    val redactLiterals: List<String> = emptyList()
)

data class CapabilitySnapshot(
    val truth: String,
    val paperSources: List<String>,
    val paperSizes: List<String>,
    val qualities: List<String>,
    val colorModes: List<String>,
    val duplexModes: List<String>,
    val mediaTypes: List<String>
)

data class StatusSnapshot(
    val reachabilityTruth: String,
    val onlineTruth: String,
    val consumablesTruth: String,
    val trayTruth: String,
    val paperTruth: String,
    val errorTruth: String,
    val tonerStatus: String,
    val paperStatus: String,
    val trayStatusJson: String,
    val details: String
)

data class DiagnosticSnapshot(
    val endpointHost: String,
    val endpointPort: Int,
    val endpointPath: String,
    val endpointServiceType: String,
    val endpointClass: String,
    val endpointReason: String,
    val diagnosticsJson: String,
    val traceId: String
)

data class PrintAttemptSnapshot(
    val requestId: String,
    /**
     * 34.1: the network protocol that carried the attempt, empty when it went over USB or Bluetooth. The column
     * keeps its candidate value; this snapshot is built at send time, so it can be truthful without moving it.
     */
    val protocol: String,
    val status: String,
    val message: String,
    val createdAt: Long,
    val completedAt: Long,
    val pageRange: String,
    val copies: Int,
    /** 34.1: which channel carried the attempt (JobTransport name), or null when it was not recorded. */
    val transport: String? = null
)

data class AiExplainRequest(
    val identity: PrinterIdentitySnapshot,
    val capabilities: CapabilitySnapshot,
    val status: StatusSnapshot,
    val diagnostics: DiagnosticSnapshot,
    val recentAttempt: PrintAttemptSnapshot? = null,
    val includeRawDocumentContent: Boolean = false
)

data class AiSuggestRequest(
    val identity: PrinterIdentitySnapshot,
    val capabilities: CapabilitySnapshot,
    val status: StatusSnapshot,
    val diagnostics: DiagnosticSnapshot
)

data class AiTroubleshootRequest(
    val identity: PrinterIdentitySnapshot,
    val status: StatusSnapshot,
    val diagnostics: DiagnosticSnapshot,
    val recentAttempt: PrintAttemptSnapshot? = null
)

data class AiChatMessage(
    val role: String,
    val text: String,
    val timestamp: Long = System.currentTimeMillis()
)

data class AiChatRequest(
    val printer: PrinterIdentitySnapshot?,
    val status: StatusSnapshot?,
    val diagnostics: DiagnosticSnapshot?,
    val recentJobs: List<PrintAttemptSnapshot>,
    val history: List<AiChatMessage>,
    val userMessage: String
)

data class AiChatResponse(
    val answer: String,
    val providerId: String,
    val traceId: String,
    val latencyMs: Long
)

data class AiExplainResponse(
    val summary: String,
    val confirmedFacts: List<AiFact>,
    val inferredPossibilities: List<AiFact>,
    val unknowns: List<String>,
    val recommendations: List<String>,
    val caution: String,
    val providerId: String,
    val traceId: String,
    val latencyMs: Long
)

data class AiSuggestResponse(
    val recommendations: List<String>,
    val providerId: String,
    val traceId: String,
    val latencyMs: Long
)

data class AiTroubleshootResponse(
    val primaryCauseHypotheses: List<String>,
    val safeChecks: List<String>,
    val nextActions: List<String>,
    val providerId: String,
    val traceId: String,
    val latencyMs: Long
)

data class AiAvailabilitySnapshot(
    val enabled: Boolean,
    val optedIn: Boolean,
    val providerId: String,
    val hasApiKey: Boolean,
    val healthy: Boolean,
    val available: Boolean,
    val reason: String,
    val lastCheckedAt: Long = 0L,
    val lastLatencyMs: Long = -1L
)

data class AiRuntimeConfig(
    val enabled: Boolean,
    val providerId: String,
    val timeoutMs: Int,
    val retryCount: Int,
    val allowRawDocumentContent: Boolean
)

fun PrinterDevice.toIdentitySnapshot(): PrinterIdentitySnapshot {
    return PrinterIdentitySnapshot(
        printerId = id,
        name = customName.ifBlank { name },
        vendor = brandHint.ifBlank { "Unknown" },
        model = modelHint.ifBlank { "Unknown" },
        family = vendorProfile.ifBlank { "Unknown" },
        endpointHost = endpointHost.ifBlank { hostName.ifBlank { ip } },
        endpointPort = endpointPort,
        endpointPath = endpointPath,
        endpointClass = endpointClassification.ifBlank { "Unknown" },
        protocolGuess = endpointProtocolGuess.ifBlank {
            when {
                ippSupported -> "IPP"
                rawSupported -> "RAW"
                lpdSupported -> "LPD"
                else -> "Unknown"
            }
        },
        redactLiterals = listOf(
            endpointHost.ifBlank { hostName.ifBlank { ip } },
            hostName,
            mdnsName,
            ip
        ).map { it.trim() }.filter { it.isNotBlank() }.distinct()
    )
}

fun PrinterDevice.toCapabilitySnapshot(): CapabilitySnapshot {
    return CapabilitySnapshot(
        truth = capabilityTruth,
        paperSources = supportedPaperSources.split(',').map { it.trim() }.filter { it.isNotBlank() },
        paperSizes = supportedPaperSizes.split(',').map { it.trim() }.filter { it.isNotBlank() },
        qualities = supportedQualities.split(',').map { it.trim() }.filter { it.isNotBlank() },
        colorModes = supportedColorModes.split(',').map { it.trim() }.filter { it.isNotBlank() },
        duplexModes = supportedDuplexModes.split(',').map { it.trim() }.filter { it.isNotBlank() },
        mediaTypes = supportedMediaTypes.split(',').map { it.trim() }.filter { it.isNotBlank() }
    )
}

fun PrinterDevice.toStatusSnapshot(): StatusSnapshot {
    return StatusSnapshot(
        reachabilityTruth = reachabilityTruth,
        onlineTruth = onlineTruth,
        consumablesTruth = consumablesTruth,
        trayTruth = trayTruth,
        paperTruth = paperTruth,
        errorTruth = errorTruth,
        tonerStatus = tonerStatus,
        paperStatus = paperStatus,
        trayStatusJson = trayStatusJson,
        details = lastStatusDetails
    )
}

fun PrinterDevice.toDiagnosticSnapshot(traceId: String): DiagnosticSnapshot {
    return DiagnosticSnapshot(
        endpointHost = endpointHost.ifBlank { hostName.ifBlank { ip } },
        endpointPort = endpointPort,
        endpointPath = endpointPath,
        endpointServiceType = endpointServiceType,
        endpointClass = endpointClassification,
        endpointReason = endpointReason,
        diagnosticsJson = diagnosticsJson,
        traceId = traceId
    )
}

fun PrintJob.toAttemptSnapshot(): PrintAttemptSnapshot {
    return PrintAttemptSnapshot(
        requestId = traceId.ifBlank { "JOB-${id.take(8)}" },
        protocol = carriedProtocolOrEmpty(),
        status = status,
        message = message,
        createdAt = createdAt,
        completedAt = completedAt,
        pageRange = pageRange,
        copies = copies,
        transport = transport
    )
}

fun AiExplainRequest.toJson(): JSONObject {
    return JSONObject().apply {
        put("identity", identity.toJson())
        put("capabilities", capabilities.toJson())
        put("status", status.toJson())
        put("diagnostics", diagnostics.toJson())
        if (recentAttempt != null) put("recentAttempt", recentAttempt.toJson())
        put("includeRawDocumentContent", includeRawDocumentContent)
    }
}

fun AiSuggestRequest.toJson(): JSONObject {
    return JSONObject().apply {
        put("identity", identity.toJson())
        put("capabilities", capabilities.toJson())
        put("status", status.toJson())
        put("diagnostics", diagnostics.toJson())
    }
}

fun AiTroubleshootRequest.toJson(): JSONObject {
    return JSONObject().apply {
        put("identity", identity.toJson())
        put("status", status.toJson())
        put("diagnostics", diagnostics.toJson())
        if (recentAttempt != null) put("recentAttempt", recentAttempt.toJson())
    }
}

fun AiChatRequest.toJson(): JSONObject {
    return JSONObject().apply {
        if (printer != null) put("printer", printer.toJson())
        if (status != null) put("status", status.toJson())
        if (diagnostics != null) put("diagnostics", diagnostics.toJson())
        put("recentJobs", JSONArray().apply { recentJobs.forEach { put(it.toJson()) } })
        put("history", JSONArray().apply {
            history.takeLast(8).forEach { message ->
                put(JSONObject().put("role", message.role).put("text", message.text).put("timestamp", message.timestamp))
            }
        })
        put("userMessage", userMessage)
    }
}

private fun PrinterIdentitySnapshot.toJson(): JSONObject {
    return JSONObject().apply {
        put("printerId", printerId)
        put("vendor", vendor)
        put("model", model)
        put("family", family)
        // The network address stays on this device, and so does the name: it is what the user typed
        // for their own printer, and the model and family already say what the device is. Neither a
        // LAN IP nor someone's own label for their printer buys the model a better answer.
        put("endpointClass", endpointClass)
        put("protocolGuess", protocolGuess)
    }
}

private fun CapabilitySnapshot.toJson(): JSONObject {
    return JSONObject().apply {
        put("truth", truth)
        put("paperSources", JSONArray(paperSources))
        put("paperSizes", JSONArray(paperSizes))
        put("qualities", JSONArray(qualities))
        put("colorModes", JSONArray(colorModes))
        put("duplexModes", JSONArray(duplexModes))
        put("mediaTypes", JSONArray(mediaTypes))
    }
}

private fun StatusSnapshot.toJson(): JSONObject {
    return JSONObject().apply {
        put("reachabilityTruth", reachabilityTruth)
        put("onlineTruth", onlineTruth)
        put("consumablesTruth", consumablesTruth)
        put("trayTruth", trayTruth)
        put("paperTruth", paperTruth)
        put("errorTruth", errorTruth)
        put("tonerStatus", tonerStatus)
        put("paperStatus", paperStatus)
        put("trayStatusJson", trayStatusJson)
        put("details", details)
    }
}

private fun DiagnosticSnapshot.toJson(): JSONObject {
    return JSONObject().apply {
        // Same rule as the identity: no address, no port, no path. The service type and the
        // classification still say what kind of endpoint it is.
        put("endpointServiceType", endpointServiceType)
        put("endpointClass", endpointClass)
        put("endpointReason", endpointReason)
        put("diagnosticsJson", diagnosticsJson)
        put("traceId", traceId)
    }
}

internal fun PrintAttemptSnapshot.toJson(): JSONObject {
    return JSONObject().apply {
        put("requestId", requestId)
        // 34.1: absent rather than empty, so the model is not handed a field with nothing in it, and the
        // transport is there for a job that never spoke a protocol.
        if (protocol.isNotBlank()) put("protocol", protocol)
        if (!transport.isNullOrBlank()) put("transport", transport)
        put("status", status)
        // The message is copied verbatim from the print path, so on the IPP path it can be a
        // diagnostic dump, and an exception there carries the document's local path with it. The
        // consent screen promises file names never leave, so the field is scrubbed where it is
        // serialised: no caller can put it in a prompt unscrubbed.
        put("message", AiPromptRedaction.scrub(message))
        put("createdAt", createdAt)
        put("completedAt", completedAt)
        put("pageRange", pageRange)
        put("copies", copies)
    }
}

fun newAiTraceId(prefix: String = "AI"): String {
    return "${prefix}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
}
