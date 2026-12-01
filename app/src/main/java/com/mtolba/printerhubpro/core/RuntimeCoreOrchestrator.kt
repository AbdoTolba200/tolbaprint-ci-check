package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.security.CredentialVault
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.endpointHostResolved
import com.mtolba.printerhubpro.model.endpointPathResolved
import com.mtolba.printerhubpro.model.endpointPortResolved
import com.mtolba.printerhubpro.model.protocolGuessResolved
import com.mtolba.printerhubpro.model.resolvedIppUrl
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.net.URI

class RuntimeCoreOrchestrator {

    data class ProbeBundle(
        val printer: PrinterDevice,
        val ippResult: RustNetBridge.IppOperationResult?,
        val snmpResult: RustNetBridge.SnmpProbeResult?,
        val pjlResult: RustNetBridge.PjlProbeResult?
    )

    fun probeAndMerge(
        printer: PrinterDevice,
        timeoutMs: Int,
        snmpEnabled: Boolean,
        snmpCommunity: String,
        traceId: String,
        allowSelfSignedTls: Boolean = false
    ): ProbeBundle {
        DiagnosticsEngine.log(traceId, "core", "probe start", mapOf("printerId" to printer.id, "ip" to printer.ip))

        val endpoint = resolveIppEndpoint(printer, allowSelfSignedTls)
        val ippResult = endpoint?.let {
            registerPrinterCredentials(printer, it.host, it.port)
            runCatching {
                RustNetBridge.ippGetPrinterAttributes(
                    endpoint = it,
                    timeoutMs = timeoutMs.coerceAtLeast(2500),
                    requestTraceId = traceId
                )
            }.onSuccess { result ->
                DiagnosticsEngine.log(
                    traceId,
                    "ipp",
                    "Get-Printer-Attributes completed",
                    mapOf(
                        "ok" to result.ok.toString(),
                        "classification" to result.classification,
                        "reason" to result.reason
                    )
                )
            }.onFailure { error ->
                DiagnosticsEngine.log(traceId, "ipp", "Get-Printer-Attributes failed", mapOf("error" to (error.message ?: "unknown")))
            }.getOrNull()
        }

        val snmpHost = printer.ip.takeIf { it.isNotBlank() && it != "0.0.0.0" }
        val snmpResult = if (snmpEnabled && snmpHost != null) {
            runCatching {
                RustNetBridge.snmpProbe(
                    host = snmpHost,
                    community = snmpCommunity.ifBlank { "public" },
                    timeoutMs = timeoutMs.coerceAtLeast(1200),
                    requestTraceId = traceId
                )
            }.onSuccess { result ->
                DiagnosticsEngine.log(
                    traceId,
                    "snmp",
                    "SNMP probe completed",
                    mapOf(
                        "ok" to result.ok.toString(),
                        "classification" to result.classification,
                        "reason" to result.reason,
                        "trayCount" to result.trayCount.toString()
                    )
                )
            }.onFailure { error ->
                DiagnosticsEngine.log(traceId, "snmp", "SNMP probe failed", mapOf("error" to (error.message ?: "unknown")))
            }.getOrNull()
        } else {
            null
        }

        val pjlResult = if (printer.rawSupported || printer.endpointPortResolved() == 9100) {
            val host = printer.ip.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: printer.endpointHostResolved()
            if (host.isNotBlank()) {
                runCatching {
                    RustNetBridge.pjlProbe(
                        host = host,
                        port = printer.rawPort.takeIf { it > 0 } ?: 9100,
                        timeoutMs = timeoutMs.coerceAtLeast(1200),
                        requestTraceId = traceId
                    )
                }.onSuccess { result ->
                    DiagnosticsEngine.log(
                        traceId,
                        "pjl",
                        "PJL probe completed",
                        mapOf(
                            "ok" to result.ok.toString(),
                            "classification" to result.classification,
                            "reason" to result.reason
                        )
                    )
                }.onFailure { error ->
                    DiagnosticsEngine.log(traceId, "pjl", "PJL probe failed", mapOf("error" to (error.message ?: "unknown")))
                }.getOrNull()
            } else {
                null
            }
        } else {
            null
        }

        val mergedSnapshot = TruthfulStateEngine.mergeFromRust(
            printer = printer,
            ippResult = ippResult,
            snmpResult = snmpResult,
            pjlResult = pjlResult,
            traceId = traceId
        )

        val updated = TruthfulStateEngine.applySnapshot(printer, mergedSnapshot).copy(
            endpointHost = endpoint?.host ?: printer.endpointHost,
            endpointPort = endpoint?.port ?: printer.endpointPort,
            endpointPath = endpoint?.path ?: printer.endpointPath,
            endpointProtocolGuess = endpoint?.protocolHint ?: printer.endpointProtocolGuess,
            endpointServiceType = endpoint?.serviceType ?: printer.endpointServiceType,
            endpointClassification = ippResult?.classification ?: printer.endpointClassification,
            endpointReason = ippResult?.reason ?: printer.endpointReason,
            lastStatusDetails = listOf(
                printer.lastStatusDetails,
                DiagnosticsEngine.asText(traceId)
            ).filter { it.isNotBlank() }.joinToString("\n")
        )

        DiagnosticsEngine.log(traceId, "core", "probe merged", mapOf("onlineTruth" to updated.onlineTruth, "reachability" to updated.reachabilityTruth))

        return ProbeBundle(
            printer = updated,
            ippResult = ippResult,
            snmpResult = snmpResult,
            pjlResult = pjlResult
        )
    }

    private val credentialVault: CredentialVault by lazy { CredentialVault.create() }

    /** Phase 1 (P0): decrypt the saved printer credential and hand it to the Rust engine. */
    private fun registerPrinterCredentials(printer: PrinterDevice, host: String, port: Int) {
        val password = credentialVault.decrypt(printer.authPassword)
        RustNetBridge.setIppCredentials(host, port, printer.authUser, password)
        com.mtolba.printerhubpro.security.TlsPinStore.apply(host, port)
    }

    private fun resolveIppEndpoint(printer: PrinterDevice, allowSelfSignedTls: Boolean): RustNetBridge.IppEndpoint? {
        var host = printer.endpointHostResolved().trim().trimEnd('.')
        var port = printer.endpointPortResolved()
        var path = printer.endpointPathResolved().ifBlank { "/" }
        var protocolHint = printer.protocolGuessResolved()

        val ippUrl = printer.resolvedIppUrl().trim()
        if (ippUrl.isNotBlank()) {
            runCatching { URI(ippUrl) }.getOrNull()?.let { uri ->
                host = uri.host?.trim()?.trimEnd('.').orEmpty().ifBlank { host }
                if (uri.port > 0) port = uri.port
                path = uri.path.orEmpty().ifBlank { path }
                if (!path.startsWith('/')) path = "/$path"
                protocolHint = when {
                    uri.scheme.equals("https", true) || uri.scheme.equals("ipps", true) -> "IPPS"
                    uri.scheme.equals("http", true) || uri.scheme.equals("ipp", true) -> "IPP"
                    else -> protocolHint
                }
            }
        }

        if (host.isBlank() || host == "0.0.0.0") return null
        if (port <= 0) port = if (protocolHint.equals("IPPS", true)) 443 else 631
        // Never send IPP requests to raw/LPD endpoints: an HTTP POST into port
        // 9100 is consumed by the printer as a raw job (garbage pages) and the
        // IPP result is guaranteed to fail. Explicit ippUrl still wins.
        if (printer.ippUrl.isBlank() && !printer.ippSupported && (port == 9100 || port == 515)) {
            return null
        }
        return RustNetBridge.IppEndpoint(
            host = host,
            port = port,
            path = path,
            serviceType = printer.endpointServiceType.ifBlank { "_ipp._tcp.local" },
            protocolHint = protocolHint,
            allowSelfSignedTls = allowSelfSignedTls
        )
    }
}