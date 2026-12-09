package com.mtolba.printerhubpro.network

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.WpsInfo
import android.nfc.NfcAdapter
import android.os.Build
import androidx.core.content.ContextCompat
import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.core.MdnsDiscovery
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.DiscoveryChannel
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Spec 42.4/H9: the discovery pipeline's answer, not just its device list. The LAN sweep's own
 * report rides along so "no printers found" and "the search stopped early" stay different.
 */
data class DiscoveryResult(
    val devices: List<PrinterDevice>,
    val lanSweep: LanSweep? = null
)

object AndroidDiscoveryTools {
    /**
     * I-2 (spec §3): cooperative discovery cancellation. `isCancelled` is polled
     * between channel discoveries so a stopDiscovery() call ends the remaining
     * channels instead of letting the full pipeline finish in the background.
     * Channels already in flight (LAN subnet sweep, mDNS timeout) finish their
     * current step; nothing after them runs once cancelled.
     */
    suspend fun discoverAll(
        context: Context,
        settings: AppSettings,
        isCancelled: () -> Boolean = { false },
        /**
         * The network-trust decision for this sweep. Production passes nothing and the engine
         * answers; a JVM test passes a fixed decision, because the native runtime does not exist
         * under Robolectric and what such a test is about is which channels run, not the gate.
         */
        trustDecision: RustNetBridge.NetworkTrustEvaluation? = null
    ): DiscoveryResult {
        android.util.Log.d("AndroidDiscoveryTools", "=== DISCOVERY PIPELINE START ===")
        // Spec 42.3/42.4: the three facts the sweep gate needs and Android owns. The decision itself is the
        // engine's (nativeEvaluateNetworkTrust); this only gathers and forwards.
        val trust = trustDecision ?: run {
            val networkFacts = ActiveNetworkInfo.read(context)
            RustNetBridge.evaluateNetworkTrust(
                hasIpv4Lan = networkFacts.hasIpv4Lan,
                localAddress = networkFacts.localAddress,
                prefixLength = networkFacts.prefixLength,
                gateway = networkFacts.gateway,
                confirmedNetworkIds = com.mtolba.printerhubpro.security.TrustedNetworks.confirmed()
            )
        }
        val noticeAcknowledged = com.mtolba.printerhubpro.security.ScanNoticeStore.acknowledged(context)
        var lanSweep: LanSweep? = null
        val all = buildList {
            if (isCancelled()) return DiscoveryResult(emptyList())
            android.util.Log.d("AndroidDiscoveryTools", "Starting discovery chain...")
            addAll(safeDiscover("LAN") {
                if (settings.lanDiscoveryEnabled) {
                    val sweep = PrinterNetworkTools.scanSubnet(
                        context = context,
                        settings = settings,
                        networkKind = trust.sweepNetworkKind,
                        networkConfirmed = trust.networkConfirmed,
                        noticeAcknowledged = noticeAcknowledged
                    )
                    lanSweep = sweep
                    sweep.devices
                } else {
                    emptyList()
                }
            })
            if (isCancelled()) return DiscoveryResult(emptyList())
            addAll(safeDiscover("MDNS") { if (settings.mdnsEnabled) MdnsDiscovery.discoverMdns(context, settings.timeoutMs.coerceIn(2000, 8000)) else emptyList() })
            if (isCancelled()) return DiscoveryResult(emptyList())
            // §3.1/§51.11: SSDP finds the printers that answer neither mDNS nor a probe but
            // still publish a UPnP description. Same LAN toggle as the subnet sweep, because
            // both are local-network channels; a dedicated switch would need an AppSettings
            // field, which lives outside this slice.
            addAll(safeDiscover("SSDP") { if (settings.lanDiscoveryEnabled) SsdpDiscovery.discover(context, settings.timeoutMs.coerceIn(2000, 5000), isCancelled) else emptyList() })
            if (isCancelled()) return DiscoveryResult(emptyList())
            addAll(safeDiscover("WIFI_DIRECT") { if (settings.wifiDirectEnabled) discoverWifiDirect(context) else emptyList() })
            if (isCancelled()) return DiscoveryResult(emptyList())
            addAll(safeDiscover("BLUETOOTH") { if (settings.bluetoothDiscoveryEnabled) discoverBluetooth(context) else emptyList() })
            if (isCancelled()) return DiscoveryResult(emptyList())
            addAll(safeDiscover("NFC") { if (settings.nfcDiscoveryEnabled) discoverNfc(context) else emptyList() })
            if (isCancelled()) return DiscoveryResult(emptyList())
            addAll(safeDiscover("USB") { if (settings.usbDiscoveryEnabled) discoverUsbDevices(context) else emptyList() })
        }
        if (isCancelled()) return DiscoveryResult(emptyList())
        android.util.Log.d("AndroidDiscoveryTools", "Discovery chain collected ${all.size} candidates before merge")
        val merged = mergeByIdentity(all)
        // §3.2: Printer Identity Matching. mergeByIdentity above keys on the address, so a
        // device that moved (new DHCP lease, mDNS address differing from the LAN sweep)
        // still arrives as two rows. Collapse the ones that reported the same MAC or serial.
        val identified = DiscoveryIdentityMerge.collapseSameDevice(merged)
        if (identified.size != merged.size) {
            android.util.Log.d(
                "AndroidDiscoveryTools",
                "identity merge collapsed ${merged.size - identified.size} duplicate row(s)"
            )
        }
        android.util.Log.d("AndroidDiscoveryTools", "=== DISCOVERY PIPELINE END === Final: ${identified.size} devices")
        return DiscoveryResult(identified, lanSweep)
    }

    private suspend fun safeDiscover(channel: String, block: suspend () -> List<PrinterDevice>): List<PrinterDevice> {
        return runCatching { 
            android.util.Log.d("AndroidDiscoveryTools", "safeDiscover: Starting $channel discovery")
            val result = block()
            android.util.Log.d("AndroidDiscoveryTools", "safeDiscover: $channel returned ${result.size} devices")
            result
        }.getOrElse { error ->
            android.util.Log.e("AndroidDiscoveryTools", "safeDiscover: $channel CRASHED - ${error.message}", error)
            listOf(
                discoveryNotice(
                    channel = channel,
                    title = "$channel discovery notice",
                    details = error.message ?: error.javaClass.simpleName
                )
            )
        }
    }

    private suspend fun discoverWifiDirect(context: Context): List<PrinterDevice> {
        android.util.Log.d("AndroidDiscoveryTools", "Starting Wi-Fi Direct discovery")
        val hasFeature = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)
        if (!hasFeature) {
            android.util.Log.i("AndroidDiscoveryTools", "Wi-Fi Direct not supported on this device")
            return emptyList()
        }
        if (!hasWifiDirectPermissions(context)) {
            return listOf(
                discoveryNotice(
                    channel = DiscoveryChannel.WIFI_DIRECT.name,
                    title = "Wi-Fi Direct requires permissions",
                    details = "Grant location and Nearby Wi-Fi Devices permissions so peer discovery can run reliably."
                )
            )
        }
        val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager ?: return emptyList()
        val channel = runCatching { manager.initialize(context, context.mainLooper, null) }.getOrNull() ?: return emptyList()
        val peers = runCatching {
            withTimeoutOrNull(3500) {
                suspendCancellableCoroutine<List<WifiP2pDevice>> { continuation ->
                    manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            runCatching {
                                manager.requestPeers(channel) { peerList ->
                                    android.util.Log.d("AndroidDiscoveryTools", "Wi-Fi Direct peers found: ${peerList.deviceList.size}")
                                    if (continuation.isActive) {
                                        continuation.resume(peerList.deviceList.filterNotNull())
                                    }
                                }
                            }.getOrElse { error ->
                                android.util.Log.w("AndroidDiscoveryTools", "Error requesting Wi-Fi Direct peers: ${error.message}")
                                if (continuation.isActive) {
                                    continuation.resume(emptyList())
                                }
                            }
                        }

                        override fun onFailure(reason: Int) {
                            android.util.Log.w("AndroidDiscoveryTools", "Wi-Fi Direct discovery failed: reason=$reason")
                            if (continuation.isActive) {
                                continuation.resume(emptyList())
                            }
                        }
                    })
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())

        if (peers.isEmpty()) {
            return listOf(
                PrinterDevice(
                    id = UUID.randomUUID().toString(),
                    name = "Wi-Fi Direct Discovery",
                    customName = "Wi-Fi Direct",
                    ip = pseudoIpFor("wifi-direct"),
                    category = "Notice",
                    connectionType = "Wi-Fi Direct",
                    connectionAddress = "No peers found",
                    discoveryChannels = DiscoveryChannel.WIFI_DIRECT.name,
                    deviceKind = "System Notice",
                    rawSupported = false,
                    ippSupported = false,
                    lpdSupported = false,
                    webSupported = false,
                    healthSummary = "Wi-Fi Direct active",
                    lastStatusDetails = "No peers returned. Ensure location + nearby permissions are granted."
                )
            )
        }
        return peers.mapNotNull { peer ->
            runCatching { 
                val device = peer.toWifiDirectPrinter()
                android.util.Log.d("AndroidDiscoveryTools", "Wi-Fi Direct peer: ${peer.deviceName} (${peer.deviceAddress})")
                device
            }.getOrElse { error ->
                android.util.Log.w("AndroidDiscoveryTools", "Failed to convert Wi-Fi Direct peer: ${error.message}")
                null
            }
        }.filter { device ->
            // Keep candidates with ANY useful discovery identity
            // Do NOT drop incomplete virtual/mobile printers
            val hasIp = device.ip.isNotBlank() && device.ip != "0.0.0.0"
            val hasAddress = device.connectionAddress.isNotBlank()
            val hasHostname = device.hostName.isNotBlank()
            val hasDiscoveryHint = device.discoveryChannels.isNotBlank()
            val hasName = device.name.isNotBlank() && device.name != "Wi-Fi Direct Printer"
            val hasProtocolHint = device.rawSupported || device.ippSupported || device.lpdSupported || device.webSupported
            
            // Include if ANY identifying information exists (not just IP/address)
            hasIp || hasAddress || hasHostname || hasDiscoveryHint || hasName || hasProtocolHint
        }
    }

    private fun discoverBluetooth(context: Context): List<PrinterDevice> {
        val adapter = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull() ?: return emptyList()
        val hasConnectPermission = hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
        val hasScanPermission = if (Build.VERSION.SDK_INT >= 31) hasPermission(context, Manifest.permission.BLUETOOTH_SCAN) else true
        
        if (!adapter.isEnabled || !hasConnectPermission || !hasScanPermission) {
            return listOf(
                PrinterDevice(
                    id = UUID.randomUUID().toString(),
                    name = "Bluetooth notice",
                    customName = "Bluetooth",
                    ip = pseudoIpFor("bluetooth-locked"),
                    category = "Notice",
                    connectionType = "Bluetooth",
                    connectionAddress = "Permission/Adapter required",
                    discoveryChannels = DiscoveryChannel.BLUETOOTH.name,
                    deviceKind = "System Notice",
                    healthSummary = "Bluetooth discovery restricted",
                    lastStatusDetails = "Grant BLUETOOTH_CONNECT${if (Build.VERSION.SDK_INT >= 31) " and BLUETOOTH_SCAN" else ""} and enable Bluetooth to fetch paired printers."
                )
            )
        }

        return runCatching {
            adapter.bondedDevices.mapNotNull { device ->
                runCatching {
                    val kind = device.bluetoothClass?.majorDeviceClass
                    val deviceName = device.name.orEmpty()
                    val looksPrinter = kind == BluetoothClass.Device.Major.IMAGING ||
                        deviceName.contains("print", true) ||
                        deviceName.contains("hp", true) ||
                        deviceName.contains("brother", true) ||
                        deviceName.contains("canon", true) ||
                        deviceName.contains("zebra", true) ||
                        deviceName.contains("epson", true)
                    
                    if (!looksPrinter) return@runCatching null

                    PrinterDevice(
                        id = UUID.randomUUID().toString(),
                        name = deviceName.ifBlank { "Bluetooth Printer" },
                        customName = "BT: ${deviceName.ifBlank { "Printer" }}",
                        ip = pseudoIpFor("bt-${device.address.orEmpty()}"),
                        // A paired printer is a real printable transport candidate.  The
                        // pseudo IP is only a UI identity; Bluetooth dispatch uses the
                        // validated MAC in connectionAddress and must not be hidden as a
                        // discovery notice (notices are intentionally filtered from print
                        // selection).
                        category = "Discovered",
                        connectionType = "Bluetooth",
                        connectionAddress = device.address.orEmpty(),
                        discoveryChannels = DiscoveryChannel.BLUETOOTH.name,
                        deviceKind = "Bluetooth paired printer",
                        rawSupported = false,
                        ippSupported = false,
                        lpdSupported = false,
                        webSupported = false,
                        healthSummary = "Paired Bluetooth device",
                        lastStatusDetails = "Address: ${device.address.orEmpty()}"
                    )
                }.getOrNull()
            }
        }.getOrElse { error ->
            listOf(discoveryNotice(DiscoveryChannel.BLUETOOTH.name, "Bluetooth discovery notice", error.message ?: "Bluetooth failure"))
        }
    }

    private fun discoverNfc(context: Context): List<PrinterDevice> {
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull() ?: return emptyList()
        if (!adapter.isEnabled) {
            return listOf(
                PrinterDevice(
                    id = UUID.randomUUID().toString(),
                    name = "NFC Print Tag Candidate",
                    customName = "NFC",
                    ip = pseudoIpFor("nfc-disabled"),
                    category = "Notice",
                    connectionType = "NFC",
                    connectionAddress = "NFC disabled",
                    discoveryChannels = DiscoveryChannel.NFC.name,
                    deviceKind = "Tap-to-Print",
                    healthSummary = "NFC available but disabled",
                    lastStatusDetails = "Enable NFC to detect printer tags."
                )
            )
        }
        return listOf(
            PrinterDevice(
                id = UUID.randomUUID().toString(),
                name = "NFC Tap-to-Print Ready",
                customName = "NFC Printer Profile",
                ip = pseudoIpFor("nfc-ready"),
                category = "Notice",
                connectionType = "NFC",
                connectionAddress = "NDEF profile expected",
                discoveryChannels = DiscoveryChannel.NFC.name,
                deviceKind = "Tap-to-Print profile",
                healthSummary = "NFC enabled",
                lastStatusDetails = "Attach NDEF containing printer endpoint and profile key."
            )
        )
    }

    private fun discoverUsbDevices(context: Context): List<PrinterDevice> {
        val hasHost = context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
        if (!hasHost) return emptyList()
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        val devices = manager.deviceList.values.toList()
        if (devices.isEmpty()) {
            return listOf(
                discoveryNotice(
                    channel = DiscoveryChannel.USB.name,
                    title = "USB host ready",
                    details = "No USB printer is connected right now. Connect a printer, then scan again."
                )
            )
        }
        val discovered = devices.mapNotNull { device ->
            val usbInterface = (0 until device.interfaceCount)
                .map { device.getInterface(it) }
                .firstOrNull { usb ->
                    usb.interfaceClass == UsbConstants.USB_CLASS_PRINTER ||
                        (0 until usb.endpointCount).any { index -> usb.getEndpoint(index).direction == UsbConstants.USB_DIR_OUT }
                } ?: return@mapNotNull null

            val vendorHex = "%04X".format(device.vendorId)
            val productHex = "%04X".format(device.productId)
            val displayName = listOf(
                runCatching { device.productName }.getOrNull(),
                runCatching { device.manufacturerName }.getOrNull(),
                "USB Printer $vendorHex:$productHex"
            ).firstOrNull { !it.isNullOrBlank() } ?: "USB Printer $vendorHex:$productHex"

            PrinterDevice(
                id = UUID.randomUUID().toString(),
                name = displayName,
                customName = "USB: $displayName",
                ip = pseudoIpFor("usb-${device.vendorId}-${device.productId}-${device.deviceId}"),
                category = "Discovered",
                connectionType = "USB",
                connectionAddress = "usb:${device.vendorId}:${device.productId}:${device.deviceId}",
                discoveryChannels = DiscoveryChannel.USB.name,
                deviceKind = if (usbInterface.interfaceClass == UsbConstants.USB_CLASS_PRINTER) "USB printer" else "USB output device",
                rawSupported = true,
                ippSupported = false,
                lpdSupported = false,
                webSupported = false,
                brandHint = runCatching { device.manufacturerName }.getOrNull().orEmpty(),
                modelHint = runCatching { device.productName }.getOrNull().orEmpty(),
                healthSummary = if (manager.hasPermission(device)) "USB printer ready" else "USB printer found - permission needed",
                lastStatusDetails = buildString {
                    append("VID=$vendorHex PID=$productHex | DeviceId=${device.deviceId}")
                    append(" | Interfaces=${device.interfaceCount}")
                    append(" | ")
                    append(if (manager.hasPermission(device)) "USB permission granted" else "Grant USB access before printing")
                }
            )
        }
        return if (discovered.isNotEmpty()) {
            discovered
        } else {
            listOf(
                discoveryNotice(
                    channel = DiscoveryChannel.USB.name,
                    title = "USB device attached",
                    details = "A USB device was found, but it did not expose a printer output interface."
                )
            )
        }
    }

    /** §51.21: ordering used to decide which channel's verdict survives the merge. */
    private fun verdictRank(printer: PrinterDevice): Int = when (DiscoveryFingerprint.bandOf(printer.diagnosticsJson)) {
        DeviceBand.CONFIRMED_PRINTER -> 2
        DeviceBand.PRINTER_CANDIDATE -> 1
        else -> 0
    }

    private fun mergeByIdentity(items: List<PrinterDevice>): List<PrinterDevice> {
        android.util.Log.d("AndroidDiscoveryTools", "mergeByIdentity: Starting merge of ${items.size} candidates")
        val map = linkedMapOf<String, PrinterDevice>()
        items.forEach { printer ->
            runCatching {
                val key = when {
                    printer.ip.isNotBlank() -> printer.ip
                    printer.connectionAddress.isNotBlank() -> printer.connectionAddress
                    else -> printer.name
                }
                android.util.Log.v("AndroidDiscoveryTools", "mergeByIdentity: Processing key=$key, name=${printer.name}")
                val current = map[key]
                map[key] = if (current == null) printer else {
                    // §51.21: two channels describing one host must not downgrade the
                    // fingerprint verdict. The stronger band wins, and its evidence,
                    // deviceKind and summary travel with it instead of being dropped.
                    val incomingStronger = verdictRank(printer) > verdictRank(current)
                    val base = if (incomingStronger) {
                        current.copy(
                            deviceKind = printer.deviceKind,
                            diagnosticsJson = printer.diagnosticsJson,
                            serviceSummary = printer.serviceSummary.ifBlank { current.serviceSummary }
                        )
                    } else {
                        current
                    }
                    val secondary = if (incomingStronger) current else printer
                    base.copy(
                        discoveryChannels = (current.discoveryChannels.split(',') + printer.discoveryChannels.split(','))
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                            .joinToString(","),
                        connectionAddress = current.connectionAddress.ifBlank { printer.connectionAddress },
                        connectionType = if (current.connectionType == "Manual") printer.connectionType else current.connectionType,
                        endpointHost = current.endpointHost.ifBlank { printer.endpointHost },
                        endpointPort = if (current.endpointPort > 0) current.endpointPort else printer.endpointPort,
                        endpointPath = current.endpointPath.ifBlank { printer.endpointPath },
                        endpointServiceType = listOf(current.endpointServiceType, printer.endpointServiceType).filter { it.isNotBlank() }.distinct().joinToString(" | "),
                        endpointProtocolGuess = current.endpointProtocolGuess.ifBlank { printer.endpointProtocolGuess },
                        endpointReachability = if (current.endpointReachability.equals("Reachable", true)) current.endpointReachability else printer.endpointReachability,
                        endpointClassification = if (current.endpointClassification.equals("CustomIPP", true)) current.endpointClassification else printer.endpointClassification,
                        endpointReason = listOf(current.endpointReason, printer.endpointReason).filter { it.isNotBlank() }.distinct().joinToString(" | "),
                        endpointTxtRecords = listOf(current.endpointTxtRecords, printer.endpointTxtRecords).filter { it.isNotBlank() }.distinct().joinToString("\n"),
                        healthSummary = listOf(base.healthSummary, secondary.healthSummary).filter { it.isNotBlank() }.distinct().joinToString(" | "),
                        lastStatusDetails = listOf(base.lastStatusDetails, secondary.lastStatusDetails).filter { it.isNotBlank() }.distinct().joinToString("\n")
                    )
                }
            }.onFailure { error ->
                android.util.Log.e("AndroidDiscoveryTools", "mergeByIdentity: Failed to merge ${printer.name}: ${error.message}", error)
                // Keep the printer as-is even if merge fails
                val key = printer.ip.ifBlank { printer.connectionAddress.ifBlank { printer.name } }
                if (!map.containsKey(key)) {
                    map[key] = printer
                }
            }
        }
        android.util.Log.d("AndroidDiscoveryTools", "mergeByIdentity: Completed with ${map.size} merged devices")
        return map.values.toList()
    }

    internal fun discoveryNotice(channel: String, title: String, details: String): PrinterDevice {
        return PrinterDevice(
            id = UUID.randomUUID().toString(),
            name = title,
            customName = title,
            ip = pseudoIpFor("notice-$channel-$title"),
            category = "Notice",
            connectionType = channel,
            connectionAddress = details.take(120),
            discoveryChannels = channel,
            deviceKind = "Discovery notice",
            healthSummary = "Action required",
            lastStatusDetails = details
        )
    }

    private fun hasWifiDirectPermissions(context: Context): Boolean {
        val location = hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) || hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return if (Build.VERSION.SDK_INT >= 33) {
            location && hasPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            location
        }
    }

    private fun hasPermission(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun pseudoIpFor(seed: String): String {
        val hash = seed.hashCode().let { if (it == Int.MIN_VALUE) 0 else kotlin.math.abs(it) }
        val a = ((hash / 251) % 250) + 1
        val b = (hash % 250) + 1
        return "10.255.$a.$b"
    }
}

/**
 * The real manager: the three platform calls, in the order the seam expects.
 *
 * Hardware-only. A P2P group cannot be formed on an emulator, so this class is written and compiled but no
 * test here exercises it. The decision it feeds is WifiDirectGroupFormation's and WifiDirectPeerSession's,
 * which are driven by a fake manager.
 */
private class AndroidWifiDirectGroupManager(
    private val manager: WifiP2pManager,
    private val channel: WifiP2pManager.Channel
) : WifiDirectGroupManager {

    override fun connect(deviceAddress: String, onResult: (Boolean) -> Unit) {
        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
            // WPS push-button: a printer has no screen to type a PIN into and no keypad to press one on.
            this.wps.setup = WpsInfo.PBC
        }
        runCatching {
            manager.connect(channel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = onResult(true)
                override fun onFailure(reason: Int) {
                    android.util.Log.w("AndroidDiscoveryTools", "Wi-Fi Direct connect failed: reason=$reason")
                    onResult(false)
                }
            })
        }.onFailure {
            android.util.Log.w("AndroidDiscoveryTools", "Wi-Fi Direct connect threw: ${it.message}")
            onResult(false)
        }
    }

    override fun requestGroupInfo(onInfo: (WifiDirectGroupFormation.GroupInfo?) -> Unit) {
        runCatching {
            // requestConnectionInfo is the callback that carries WifiP2pInfo; groupOwnerAddress lives there
            // and nowhere else. Discovery's requestPeers never fills it in.
            manager.requestConnectionInfo(channel) { info ->
                onInfo(
                    info?.let {
                        WifiDirectGroupFormation.GroupInfo(
                            formed = it.groupFormed,
                            groupOwnerAddress = it.groupOwnerAddress?.hostAddress,
                            isGroupOwner = it.isGroupOwner
                        )
                    }
                )
            }
        }.onFailure {
            android.util.Log.w("AndroidDiscoveryTools", "Wi-Fi Direct group info failed: ${it.message}")
            onInfo(null)
        }
    }
}

/**
 * The one place the three platform calls are made for a peer, and the only caller of the session.
 *
 * The page probe is asked about the group owner's address and nothing else: the claim is built by
 * [WifiDirectGroupFormation.claimFor], the probe is handed that claim, and the verdict goes to the row.
 * Hardware-only, as above - nothing here claims a device produced a row.
 */
internal fun openWifiDirectPeerGroup(
    context: Context,
    peer: WifiP2pDevice,
    onResult: (claim: WifiDirectPeerIdentity.Claim?, verdict: PageVerdict?) -> Unit
) {
    val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    val channel = manager?.let { runCatching { it.initialize(context, context.mainLooper, null) }.getOrNull() }
    if (manager == null || channel == null) {
        onResult(null, null)
        return
    }
    WifiDirectPeerSession(
        AndroidWifiDirectGroupManager(manager, channel),
        PrinterPageProbe(PrinterNetworkTools.pageProbeTransport())
    ).open(WifiDirectGroupFormation.Peer(peer.deviceName, peer.deviceAddress), onResult)
}

private fun WifiP2pDevice.toWifiDirectPrinter(
    claim: WifiDirectPeerIdentity.Claim? = null,
    verdict: PageVerdict? = null
): PrinterDevice {
    val display = deviceName?.ifBlank { null } ?: "Wi-Fi Direct Printer"
    // The name is worth what WifiDirectPeerIdentity says it is worth, and nothing more. A peer the group
    // gave no address to stays the notice it has always been - a name that reads like a model is permission
    // to probe, never a claim that a printer answered. Only a formed group with a model name gets a page.
    // The claim comes from WifiDirectGroupFormation, which is the only thing that knows whether a group
    // formed and what address it gave. This mapping never builds one from a bare string.
    val page = claim?.webAddress.orEmpty()
    // What the row is allowed to say about a page. webSupported comes from here and from nowhere else: the
    // address is permission to ask, and only an answer that named printing turns it on.
    val peerPage = WifiDirectPeerIdentity.pageOutcome(verdict)
    return PrinterDevice(
        id = UUID.randomUUID().toString(),
        name = display,
        customName = "P2P: $display",
        ip = if (claim != null) page.removePrefix("http://").trimEnd('/') else "0.0.0.0",
        // Discovered, not Printer: the peer was found on a formed group and the group gave it an address.
        // That is the whole of what is established here - see webSupported below.
        category = if (claim != null) "Discovered" else "Notice",
        connectionType = "Wi-Fi Direct",
        connectionAddress = deviceAddress.orEmpty(),
        discoveryChannels = DiscoveryChannel.WIFI_DIRECT.name,
        deviceKind = if (claim != null) "Wi-Fi Direct peer ${peerPage.deviceKind}" else "Wi-Fi Direct peer",
        rawSupported = false,
        // I-1 (spec §3): a Wi-Fi Direct peer has NO confirmed protocol support —
        // the MAC address alone proves nothing about IPP. The previous fabricated
        // `ippSupported = true` made non-printable peers look printable; peers stay
        // honest non-printable notices (category=Notice) until a real endpoint probe
        // confirms a protocol.
        ippSupported = false,
        lpdSupported = false,
        // An address to try is not a page that answered, so webSupported stays false until the probe has
        // asked and something answered. The same standard as ippSupported and lpdSupported above: a route
        // is not a capability. The probe sets this, and only the probe.
        webSupported = claim != null && peerPage.webSupported,
        healthSummary = if (claim != null) "Wi-Fi Direct peer on a formed group" else "Wi-Fi Direct peer discovered",
        lastStatusDetails = if (claim != null) {
            "Page to try: $page ${peerPage.deviceKind} | ${peerPage.details} | Address: ${deviceAddress.orEmpty()} | Status: $status"
        } else {
            "Address: ${deviceAddress.orEmpty()} | Status: $status"
        }
    )
}

