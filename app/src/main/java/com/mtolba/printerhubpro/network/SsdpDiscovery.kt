package com.mtolba.printerhubpro.network

import android.content.Context
import android.net.wifi.WifiManager
import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.core.FingerprintSignals
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * SSDP / UPnP discovery (spec §3.1 discovery methods, §51.11 identification layer).
 *
 * Why this exists: some printers advertise nothing on mDNS and answer no probe until
 * you print to them, but they still announce themselves over SSDP and publish a device
 * description that names the manufacturer and model. §51.11 asks for exactly that
 * description, so the device stops being an anonymous host.
 *
 * What is left here, and why: this file holds the Android half and nothing else.
 *  - the multicast lock, which is a WifiManager call and cannot leave Android;
 *  - the mapping from what the engine found into a `PrinterDevice`, which builds a
 *    `PrinterDevice` (an app model type) out of the fingerprint verdict.
 *
 * Everything that touches the wire or decides anything is the engine's
 * (`native/printer_core/src/discovery/ssdp.rs`): the search, the response parsing, which
 * locations may be read, the bounded description read, the printer filter and the dedupe.
 * `SsdpParsing` and `SsdpReader` are gone; their rules are in Rust and their coverage moved
 * with them (`tests/ssdp_wire.rs`).
 *
 * Honesty rules kept here:
 *  - an SSDP announcement proves the device exists and describes itself; it does NOT
 *    prove any printing protocol, so the protocol flags stay false until a real probe
 *    confirms one (§51.5);
 *  - the verdict below is the fingerprint's, and it is never lifted by this mapper.
 */

/** The SSDP search response headers this app uses. */
data class SsdpAnnouncement(
    val location: String = "",
    val server: String = "",
    val searchTarget: String = "",
    val uniqueServiceName: String = ""
)

/** The fields of the UPnP device description that identify a printer. */
data class SsdpDescription(
    val friendlyName: String = "",
    val manufacturer: String = "",
    val modelName: String = "",
    val deviceType: String = ""
)

data class SsdpDevice(
    val host: String = "",
    val announcement: SsdpAnnouncement = SsdpAnnouncement(),
    val description: SsdpDescription = SsdpDescription()
)

/**
 * The Android half: take the multicast lock, ask the engine, map what came back.
 */
object SsdpDiscovery {

    /** How often the caller's cancellation is relayed to the engine. */
    private const val CANCEL_POLL_MS = 50L

    suspend fun discover(
        context: Context,
        timeoutMs: Int = 2500,
        isCancelled: () -> Boolean = { false }
    ): List<PrinterDevice> = withContext(Dispatchers.IO) {
        val budget = timeoutMs.coerceIn(800, 4000)
        // An engine that is not loaded is a channel that did not run, not a network with no
        // printers on it: this goes up to the chain's safeDiscover and shows as a notice row.
        RustNetBridge.requireEngine("SSDP")
        val multicastLock = acquireMulticastLock(context)
        try {
            // The engine owns the loop and checks its cancel flag about every 50 ms; this only
            // relays the caller's cancellation to it, so a stop is prompt instead of waiting out
            // the search budget.
            val devices = relayCancellation(isCancelled, onCancel = { RustNetBridge.ssdpCancel() }) {
                // This screen holds no range and no interface: it is a plain discovery sweep, not
                // one built from a chosen subnet. "" is that fact stated, not an address invented.
                RustNetBridge.ssdpDiscover(budget, "")
            }
            if (devices.isEmpty()) return@withContext emptyList()
            val observedAt = System.currentTimeMillis()
            devices
                .mapNotNull { device ->
                    if (isCancelled()) return@withContext emptyList()
                    if (device.host.isBlank()) return@mapNotNull null
                    toPrinterDevice(device, observedAt)
                }
                .distinctBy { it.ip }
        } catch (error: Throwable) {
            android.util.Log.w("SsdpDiscovery", "SSDP search failed: ${error.message}")
            emptyList()
        } finally {
            runCatching { multicastLock?.release() }
        }
    }

    /**
     * Runs [block] while a side coroutine watches the caller's [isCancelled] and calls [onCancel]
     * once when it turns true. Split out so a test can prove the relay without the engine.
     */
    internal suspend fun <T> relayCancellation(
        isCancelled: () -> Boolean,
        onCancel: () -> Unit,
        block: suspend () -> T
    ): T = coroutineScope {
        val relay = launch {
            while (true) {
                if (isCancelled()) {
                    onCancel()
                    break
                }
                delay(CANCEL_POLL_MS)
            }
        }
        try {
            block()
        } finally {
            relay.cancel()
        }
    }

    /**
     * §51.11 + §51.5: SSDP gives identity, not a printing protocol. The verdict built
     * here therefore never claims a protocol; it records what the description said.
     */
    fun toPrinterDevice(device: RustNetBridge.SsdpDescriptionDevice, observedAtMs: Long): PrinterDevice {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = device.host,
                observedAtMs = observedAtMs,
                ssdpManufacturer = device.manufacturer,
                ssdpModelName = device.modelName,
                ssdpDeviceType = device.deviceType
            )
        )
        val name = listOf(device.modelName, device.friendlyName)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
            .ifBlank { "UPnP device" }
        val details = buildString {
            appendLine("SSDP: ${device.searchTarget.ifBlank { "-" }}")
            appendLine("Location: ${device.location}")
            if (device.server.isNotBlank()) appendLine("Server: ${device.server}")
            if (device.friendlyName.isNotBlank()) appendLine("Friendly name: ${device.friendlyName}")
            if (device.manufacturer.isNotBlank()) appendLine("Manufacturer: ${device.manufacturer}")
            if (device.modelName.isNotBlank()) appendLine("Model: ${device.modelName}")
            if (device.deviceType.isNotBlank()) appendLine("Device type: ${device.deviceType}")
            appendLine("Confidence: ${verdict.confidence}% — ${DiscoveryFingerprint.bandLabel(verdict)}")
            verdict.evidence.forEach { item -> appendLine("Evidence [${item.layer.specRow}] ${item.source}: ${item.claim}") }
        }.trim()
        return PrinterDevice(
            id = UUID.randomUUID().toString(),
            name = name,
            customName = "UPnP: $name",
            ip = device.host,
            category = "Discovered",
            connectionType = "شبكة",
            brandHint = device.manufacturer,
            modelHint = device.modelName,
            // §51.5: no protocol is claimed from an SSDP advertisement.
            rawSupported = false,
            ippSupported = false,
            lpdSupported = false,
            webSupported = false,
            discoveryChannels = "SSDP",
            deviceKind = DiscoveryFingerprint.bandLabel(verdict),
            serviceSummary = if (DiscoveryFingerprint.bandOf(DiscoveryFingerprint.evidenceJson(verdict)) == DeviceBand.UNKNOWN_DEVICE) {
                PrinterNetworkTools.NO_CONFIRMED_PROTOCOL_LABEL
            } else {
                "UPnP"
            },
            healthSummary = DiscoveryFingerprint.summaryLine(verdict),
            diagnosticsJson = DiscoveryFingerprint.evidenceJson(verdict),
            lastStatusDetails = details,
            lastSeen = observedAtMs
        )
    }

    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? = runCatching {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifi?.createMulticastLock("tolbaprint-ssdp")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }.getOrNull()
}
