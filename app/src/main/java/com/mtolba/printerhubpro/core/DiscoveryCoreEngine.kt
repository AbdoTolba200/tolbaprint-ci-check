package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import com.mtolba.printerhubpro.model.endpointHostResolved
import com.mtolba.printerhubpro.model.endpointPathResolved
import com.mtolba.printerhubpro.model.endpointPortResolved
import com.mtolba.printerhubpro.model.protocolGuessResolved
import com.mtolba.printerhubpro.nativecore.RustNetBridge

class DiscoveryCoreEngine(
    private val catalog: PrinterKnowledgeCatalog
) {

    /**
     * Identity, endpoint classification and the catalog are Rust decisions, so a missing core is a hard
     * failure here (the same rule PrinterProfileEngine applies) rather than devices coming out of discovery
     * carrying claims nothing verified. A single device the engine cannot read keeps its discovery facts and
     * gains nothing; that is logged, not silent.
     */
    fun harden(discovered: List<PrinterDevice>): List<PrinterDevice> {
        RustNetBridge.requireRuntimeActive()
        return discovered.map { printer ->
            runCatching { hardenSingle(printer) }.getOrElse { error ->
                android.util.Log.w(
                    "DiscoveryCoreEngine",
                    "Harden failed for ${printer.ip}: ${error.message}. The device keeps its discovery facts only."
                )
                printer
            }
        }
    }

    private fun hardenSingle(printer: PrinterDevice): PrinterDevice {
        val identityBlob = listOf(
            printer.name,
            printer.customName,
            printer.brandHint,
            printer.modelHint,
            printer.endpointServiceType,
            printer.lastStatusDetails,
            printer.webTitle,
            printer.webServer,
            printer.deviceKind
        ).filter { it.isNotBlank() }.joinToString(" ")

        val analysis = RustNetBridge.analyzeIdentity(identityBlob)
        val catalogEntry = catalog.findByVendor(analysis.vendor).let { exact ->
            exact ?: catalog.bestMatch(identityBlob)
        }

        val endpointHost = printer.endpointHostResolved().ifBlank { printer.ip }
        val endpointPort = printer.endpointPortResolved()
        val endpointPath = printer.endpointPathResolved().ifBlank { "/" }
        val protocolHint = printer.protocolGuessResolved()
        val endpointClass = if (endpointHost.isNotBlank()) {
            runCatching {
                RustNetBridge.classifyEndpoint(
                    host = endpointHost,
                    port = endpointPort,
                    path = endpointPath,
                    serviceType = printer.endpointServiceType,
                    protocolHint = protocolHint
                )
            }.getOrNull()
        } else {
            null
        }

        val discoveryClass = when {
            analysis.isVirtual -> "VirtualOrMobile"
            analysis.isLegacy -> "Legacy"
            analysis.modelFamily.contains("label", true) || analysis.modelFamily.contains("thermal", true) -> "LabelOrThermal"
            analysis.modelFamily.contains("mfp", true) -> "Multifunction"
            printer.discoveryChannels.contains("USB", true) -> "UsbPrinter"
            printer.discoveryChannels.contains("BLUETOOTH", true) -> "BluetoothPrinter"
            else -> "NetworkPrinter"
        }

        val channels = printer.discoveryChannels
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toMutableSet()
        if (printer.endpointServiceType.contains("ipp", true)) channels += "MDNS"
        if (printer.ip != "0.0.0.0") channels += "LAN"

        val protocolHints = catalogEntry?.protocolHints.orEmpty().joinToString(",")
        val notes = listOf(
            printer.compatibilityNotes,
            if (analysis.reasons.isNotEmpty()) analysis.reasons.joinToString(" | ") else "",
            if (protocolHints.isNotBlank()) "Catalog hints: $protocolHints" else ""
        ).filter { it.isNotBlank() }.distinct().joinToString(" | ")

        return printer.copy(
            brandHint = listOf(printer.brandHint, analysis.vendor).firstOrNull { it.isNotBlank() }.orEmpty(),
            modelHint = if (printer.modelHint.isNotBlank()) printer.modelHint else analysis.modelFamily,
            deviceKind = discoveryClass,
            vendorProfile = catalogEntry?.name ?: printer.vendorProfile,
            endpointHost = endpointHost,
            endpointPort = endpointClass?.port ?: endpointPort,
            endpointPath = endpointClass?.path ?: endpointPath,
            endpointClassification = endpointClass?.classification ?: printer.endpointClassification.ifBlank { "ReachableButUnconfirmed" },
            endpointReason = endpointClass?.reason ?: printer.endpointReason.ifBlank { "Discovery preserved endpoint hints without protocol confirmation." },
            endpointReachability = endpointClass?.classification?.let {
                if (it.equals("Unsupported", true)) ReachabilityTruth.UNKNOWN.name else ReachabilityTruth.REACHABLE.name
            } ?: printer.endpointReachability,
            endpointProtocolGuess = endpointClass?.protocolHint ?: protocolHint,
            discoveryChannels = channels.joinToString(","),
            status = if (printer.status.isBlank()) PrinterOnlineState.UNKNOWN.name else printer.status,
            reachabilityTruth = if (endpointClass == null) ReachabilityTruth.NOT_REPORTED.name else ReachabilityTruth.REACHABLE.name,
            onlineTruth = if (printer.status.isBlank()) PrinterOnlineState.NOT_REPORTED.name else printer.status,
            capabilityTruth = if (printer.capabilitiesJson.isBlank()) CapabilityAvailability.NOT_REPORTED.name else CapabilityAvailability.AVAILABLE.name,
            compatibilityNotes = notes,
            smartRecommendation = listOf(
                printer.smartRecommendation,
                catalogEntry?.knownQuirks?.joinToString(" | ").orEmpty()
            ).filter { it.isNotBlank() }.distinct().joinToString(" | "),
            diagnosticsJson = printer.diagnosticsJson.takeIf { it.isNotBlank() } ?: "{}"
        )
    }
}