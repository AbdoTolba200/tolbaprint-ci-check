package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.ErrorTelemetryState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import com.mtolba.printerhubpro.model.TrayTelemetryState
import com.mtolba.printerhubpro.model.parseCapabilityAvailability
import com.mtolba.printerhubpro.model.parseConsumableState
import com.mtolba.printerhubpro.model.parseErrorTelemetryState
import com.mtolba.printerhubpro.model.parseOnlineState
import com.mtolba.printerhubpro.model.parsePaperTelemetryState
import com.mtolba.printerhubpro.model.parseReachabilityTruth
import com.mtolba.printerhubpro.model.parseTrayTelemetryState
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stage-1 truthful-state normalization and merge helpers.
 * Unknown/NotReported/Unsupported are preserved as first-class states.
 */
object TruthfulStateEngine {

    data class CoreStatusSnapshot(
        val onlineTruth: PrinterOnlineState,
        val reachabilityTruth: ReachabilityTruth,
        val consumablesTruth: ConsumableState,
        val trayTruth: TrayTelemetryState,
        val paperTruth: PaperTelemetryState,
        val errorTruth: ErrorTelemetryState,
        val capabilityTruth: CapabilityAvailability,
        val capabilitiesJson: String,
        val trayStatusJson: String,
        val diagnosticsJson: String,
        val recommendationLines: List<String>
    )

    fun mergeFromRust(
        printer: PrinterDevice,
        ippResult: RustNetBridge.IppOperationResult?,
        snmpResult: RustNetBridge.SnmpProbeResult?,
        pjlResult: RustNetBridge.PjlProbeResult?,
        traceId: String
    ): CoreStatusSnapshot {
        val ippJson = if (ippResult == null) JSONObject().toString() else ippResult.toJson().toString()
        val snmpJson = if (snmpResult == null) JSONObject().toString() else snmpResult.toJson().toString()
        val pjlJson = if (pjlResult == null) JSONObject().toString() else pjlResult.toJson().toString()

        val merged = RustNetBridge.mergeCapabilityStatus(
            ippResultJson = ippJson,
            snmpResultJson = snmpJson,
            pjlResultJson = pjlJson,
            requestTraceId = traceId
        )

        val capabilitiesJson = JSONObject().apply {
            put("copiesSupported", merged.capabilities.copiesSupported)
            val copiesRaw = merged.capabilities.copiesSupported
            put("ippCopiesSupported", copiesRaw.isNotBlank() && !copiesRaw.equals("NOT_REPORTED", true))
            put("ippCopiesSupportedRaw", copiesRaw)
            val copiesMax = copiesRaw.substringAfter('-', "").trim().toIntOrNull()
            if (copiesMax != null) put("ippCopiesSupportedMax", copiesMax)
            put("paperSizes", JSONArray(merged.capabilities.paperSizes))
            put("trays", JSONArray(merged.capabilities.trays))
            put("duplexModes", JSONArray(merged.capabilities.duplexModes))
            put("colorModes", JSONArray(merged.capabilities.colorModes))
            put("qualityModes", JSONArray(merged.capabilities.qualityModes))
            put("mediaTypes", JSONArray(merged.capabilities.mediaTypes))
            put("capabilityTruth", merged.capabilities.capabilityTruth)
            put("mergedClassification", merged.classification)
            put("mergedReason", merged.reason)
            put("traceRequestId", merged.traceRequestId)
        }.toString()

        val trayStatusJson = JSONArray().apply {
            merged.trays.forEach { tray ->
                put(
                    JSONObject().apply {
                        put("source", tray.source)
                        put("state", tray.state)
                        put("levelPercent", tray.levelPercent)
                        put("sourceProtocol", tray.sourceProtocol)
                    }
                )
            }
        }.toString()

        val diagnosticsJson = JSONObject().apply {
            put("traceRequestId", merged.traceRequestId)
            put("classification", merged.classification)
            put("reason", merged.reason)
            put("diagnostics", JSONArray(merged.diagnostics))
            put("errors", JSONArray(merged.errors))
            put("recommendations", JSONArray(merged.recommendations))
            if (snmpResult != null) {
                put("snmpClassification", snmpResult.classification)
                put("snmpReason", snmpResult.reason)
                put("snmpRequestCount", snmpResult.requestCount)
            }
            if (pjlResult != null) {
                put("pjlClassification", pjlResult.classification)
                put("pjlReason", pjlResult.reason)
                put("pjlIdentity", pjlResult.identity)
            }
            if (ippResult != null) {
                put("ippClassification", ippResult.classification)
                put("ippReason", ippResult.reason)
                put("ippStatus", ippResult.ippStatusCode)
                put("httpStatus", ippResult.httpStatus)
            }
        }.toString()

        return CoreStatusSnapshot(
            onlineTruth = parseOnlineState(merged.onlineTruth),
            reachabilityTruth = parseReachabilityTruth(merged.reachabilityTruth),
            consumablesTruth = parseConsumableState(merged.consumablesTruth),
            trayTruth = parseTrayTelemetryState(merged.trayTruth),
            paperTruth = parsePaperTelemetryState(merged.paperTruth),
            errorTruth = parseErrorTelemetryState(merged.errorTruth),
            capabilityTruth = parseCapabilityAvailability(merged.capabilityTruth),
            capabilitiesJson = capabilitiesJson,
            trayStatusJson = trayStatusJson,
            diagnosticsJson = diagnosticsJson,
            recommendationLines = merged.recommendations
        )
    }

    fun applySnapshot(printer: PrinterDevice, snapshot: CoreStatusSnapshot): PrinterDevice {
        val recommendation = snapshot.recommendationLines.joinToString(" | ").ifBlank { printer.smartRecommendation }
        return printer.copy(
            status = snapshot.onlineTruth.name,
            endpointReachability = snapshot.reachabilityTruth.name,
            reachabilityTruth = snapshot.reachabilityTruth.name,
            onlineTruth = snapshot.onlineTruth.name,
            consumablesTruth = snapshot.consumablesTruth.name,
            trayTruth = snapshot.trayTruth.name,
            paperTruth = snapshot.paperTruth.name,
            errorTruth = snapshot.errorTruth.name,
            capabilityTruth = snapshot.capabilityTruth.name,
            capabilitiesJson = snapshot.capabilitiesJson,
            trayStatusJson = snapshot.trayStatusJson,
            diagnosticsJson = snapshot.diagnosticsJson,
            tonerStatus = snapshot.consumablesTruth.name,
            paperStatus = snapshot.paperTruth.name,
            smartRecommendation = recommendation,
            lastStatusDetails = listOf(printer.lastStatusDetails, recommendation)
                .filter { it.isNotBlank() }
                .joinToString("\n")
        )
    }

    private fun RustNetBridge.IppOperationResult.toJson(): JSONObject {
        return JSONObject().apply {
            put("ok", ok)
            put("operation", operation)
            put("traceRequestId", traceRequestId)
            put("classification", classification)
            put("reason", reason)
            put("httpStatus", httpStatus)
            put("ippStatusCode", ippStatusCode)
            put("ippStatusText", ippStatusText)
            put("requestId", requestId)
            put("attributes", JSONArray().apply {
                attributes.forEach { attr ->
                    put(
                        JSONObject().apply {
                            put("group", attr.group)
                            put("name", attr.name)
                            put("value", attr.value)
                            put("valueTag", attr.valueTag)
                        }
                    )
                }
            })
        }
    }

    private fun RustNetBridge.SnmpProbeResult.toJson(): JSONObject {
        return JSONObject().apply {
            put("ok", ok)
            put("classification", classification)
            put("reason", reason)
            put("traceRequestId", traceRequestId)
            put("onlineState", onlineState)
            put("errorState", errorState)
            put("trays", JSONArray().apply {
                trays.forEach { tray ->
                    put(
                        JSONObject().apply {
                            put("index", tray.index)
                            put("name", tray.name)
                            put("state", tray.state)
                            put("capacity", tray.capacity)
                            put("currentLevel", tray.currentLevel)
                            put("stateCode", tray.stateCode)
                        }
                    )
                }
            })
            put("consumables", JSONArray().apply {
                consumables.forEach { c ->
                    put(
                        JSONObject().apply {
                            put("index", c.index)
                            put("name", c.name)
                            put("state", c.state)
                            put("level", c.level)
                            put("maxCapacity", c.maxCapacity)
                        }
                    )
                }
            })
        }
    }

    private fun RustNetBridge.PjlProbeResult.toJson(): JSONObject {
        return JSONObject().apply {
            put("ok", ok)
            put("classification", classification)
            put("reason", reason)
            put("traceRequestId", traceRequestId)
            put("identity", identity)
            put("statusLines", JSONArray(statusLines))
        }
    }
}
