package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.printing.withStoredVerdictIfMissing
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import java.util.UUID

/**
 * What is left of mDNS parsing in Kotlin: the mapping from what the engine concluded into a
 * `PrinterDevice` (an app model type, built with `withStoredVerdictIfMissing`).
 *
 * The service types asked for, the dedupe, the resolve order, the merge by instance name, the
 * protocol flags and guess, the endpoint path and the TXT string are the engine's
 * (`native/printer_core/src/discovery/mdns.rs`); their tests moved with them
 * (`tests/mdns_wire.rs`). Nothing here decides anything about an announcement.
 */
object MdnsParsing {

    /**
     * Build the discovery-channel PrinterDevice for a merged mDNS service. Honesty rules:
     * - protocol flags are the engine's, from answered service types only
     * - reachabilityTruth/onlineTruth stay UNKNOWN: discovery never confirms online state
     * - scanner-only services are recorded with all print flags false
     */
    fun toPrinterDevice(merged: RustNetBridge.MdnsService): PrinterDevice {
        val serviceName = merged.serviceName.ifBlank { "mDNS Printer" }
        val host = merged.hostAddress
        val port = merged.port
        val endpointPath = merged.endpointPath
        val typesText = merged.serviceTypes.joinToString(" | ")
        // §51.29: an advertised service is a sign of life, not proof - the row carries the
        // verdict its own announcement and stored fields support, and none when they support none.
        return PrinterDevice(
            id = UUID.randomUUID().toString(),
            name = serviceName,
            customName = "MDNS: $serviceName",
            ip = host,
            category = "Discovered",
            connectionType = "شبكة",
            connectionAddress = if (port > 0) "$host:$port$endpointPath" else host,
            deviceKind = merged.deviceKind,
            serviceSummary = merged.summary,
            rawSupported = merged.raw,
            ippSupported = merged.ipp,
            lpdSupported = merged.lpd,
            webSupported = merged.web,
            mdnsName = merged.serviceName,
            endpointHost = host,
            endpointPort = if (port > 0) port else 0,
            endpointPath = endpointPath,
            endpointServiceType = typesText,
            endpointProtocolGuess = merged.protocolGuess,
            endpointTxtRecords = merged.txtRecords,
            reachabilityTruth = ReachabilityTruth.UNKNOWN.name,
            onlineTruth = PrinterOnlineState.UNKNOWN.name,
            discoveryChannels = "MDNS",
            healthSummary = "Discovered via mDNS",
            lastStatusDetails = buildString {
                append("mDNS service: $serviceName")
                if (typesText.isNotBlank()) append(" | Types: $typesText")
                if (host.isNotBlank()) append(" | Endpoint: $host:${if (port > 0) port.toString() else "-"}$endpointPath")
                append(" | Reachability pending: mDNS advertisement is not an online confirmation")
            }
        ).withStoredVerdictIfMissing()
    }
}
