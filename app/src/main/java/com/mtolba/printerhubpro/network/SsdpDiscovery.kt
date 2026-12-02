package com.mtolba.printerhubpro.network

import android.content.Context
import android.net.wifi.WifiManager
import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.core.FingerprintSignals
import com.mtolba.printerhubpro.model.PrinterDevice
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SSDP / UPnP discovery (spec §3.1 discovery methods, §51.11 identification layer).
 *
 * Why this exists: some printers advertise nothing on mDNS and answer no probe until
 * you print to them, but they still announce themselves over SSDP and publish a device
 * description that names the manufacturer and model. §51.11 asks for exactly that
 * description, so the device stops being an anonymous host.
 *
 * Honesty rules kept here:
 *  - an SSDP announcement proves the device exists and describes itself; it does NOT
 *    prove any printing protocol, so the protocol flags stay false until a real probe
 *    confirms one (§51.5);
 *  - only private-LAN locations are fetched (PrivateNetworkGuard), never the internet;
 *  - every fetch is bounded and the whole search has a deadline (§51.20).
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
 * Pure parsing of SSDP and UPnP text. No sockets here, so every rule below is
 * unit-testable on the JVM.
 */
object SsdpParsing {

    private const val SSDP_OK_PREFIX = "http/1.1 200"

    /** Parses one SSDP search response. Returns null when it is not a valid response. */
    fun parseSearchResponse(raw: String): SsdpAnnouncement? {
        val lines = raw.split("\r\n", "\n")
        val status = lines.firstOrNull()?.trim()?.lowercase(Locale.US).orEmpty()
        if (!status.startsWith(SSDP_OK_PREFIX)) return null
        val headers = linkedMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val separator = line.indexOf(':')
            if (separator > 0) {
                val key = line.substring(0, separator).trim().lowercase(Locale.US)
                val value = line.substring(separator + 1).trim()
                if (key.isNotBlank() && value.isNotBlank() && !headers.containsKey(key)) {
                    headers[key] = value
                }
            }
        }
        val location = headers["location"].orEmpty()
        if (location.isBlank()) return null
        return SsdpAnnouncement(
            location = location,
            server = headers["server"].orEmpty(),
            searchTarget = headers["st"].orEmpty(),
            uniqueServiceName = headers["usn"].orEmpty()
        )
    }

    /** Host part of the LOCATION URL, without port or path. */
    fun hostOf(location: String): String {
        val withoutScheme = location.substringAfter("://", location)
        val authority = withoutScheme.substringBefore('/')
        val host = if (authority.startsWith("[")) {
            authority.substringAfter('[').substringBefore(']')
        } else {
            authority.substringBefore(':')
        }
        return host.trim()
    }

    /** Extracts the identity fields from a UPnP device description document. */
    fun parseDescription(xml: String): SsdpDescription {
        if (xml.isBlank()) return SsdpDescription()
        return SsdpDescription(
            friendlyName = tagValue(xml, "friendlyName"),
            manufacturer = tagValue(xml, "manufacturer"),
            modelName = tagValue(xml, "modelName"),
            deviceType = tagValue(xml, "deviceType")
        )
    }

    /** §51.11: a UPnP device that declares itself a printer. */
    fun isPrinterDeviceType(deviceType: String): Boolean {
        val value = deviceType.lowercase(Locale.US)
        return value.contains("printer") || value.contains(":print")
    }

    /** True when anything in the description points at printing. */
    fun looksLikePrinter(description: SsdpDescription, server: String): Boolean {
        if (isPrinterDeviceType(description.deviceType)) return true
        val text = listOf(description.friendlyName, description.manufacturer, description.modelName, server)
            .joinToString(" ")
            .lowercase(Locale.US)
        return PRINTER_WORDING.any { text.contains(it) }
    }

    /** The device description is only fetched from the local network. */
    fun isFetchableLocation(location: String): Boolean {
        val lower = location.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        val host = hostOf(location)
        return host.isNotBlank() && PrivateNetworkGuard.isPrivateLanHost(host)
    }

    /**
     * §51.11 + §51.5: SSDP gives identity, not a printing protocol. The verdict built
     * here therefore never claims a protocol; it records what the description said.
     */
    fun toPrinterDevice(device: SsdpDevice, observedAtMs: Long): PrinterDevice {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = device.host,
                observedAtMs = observedAtMs,
                ssdpManufacturer = device.description.manufacturer,
                ssdpModelName = device.description.modelName,
                ssdpDeviceType = device.description.deviceType
            )
        )
        val name = listOf(device.description.modelName, device.description.friendlyName)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
            .ifBlank { "UPnP device" }
        val details = buildString {
            appendLine("SSDP: ${device.announcement.searchTarget.ifBlank { "-" }}")
            appendLine("Location: ${device.announcement.location}")
            if (device.announcement.server.isNotBlank()) appendLine("Server: ${device.announcement.server}")
            if (device.description.friendlyName.isNotBlank()) appendLine("Friendly name: ${device.description.friendlyName}")
            if (device.description.manufacturer.isNotBlank()) appendLine("Manufacturer: ${device.description.manufacturer}")
            if (device.description.modelName.isNotBlank()) appendLine("Model: ${device.description.modelName}")
            if (device.description.deviceType.isNotBlank()) appendLine("Device type: ${device.description.deviceType}")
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
            brandHint = device.description.manufacturer,
            modelHint = device.description.modelName,
            // §51.5: no protocol is claimed from an SSDP advertisement.
            rawSupported = false,
            ippSupported = false,
            lpdSupported = false,
            webSupported = false,
            discoveryChannels = "SSDP",
            deviceKind = DiscoveryFingerprint.bandLabel(verdict),
            serviceSummary = if (DiscoveryFingerprint.bandOf(DiscoveryFingerprint.evidenceJson(verdict)) == DeviceBand.UNKNOWN_DEVICE) {
                "لا بروتوكول طباعة مؤكد"
            } else {
                "UPnP"
            },
            healthSummary = DiscoveryFingerprint.summaryLine(verdict),
            diagnosticsJson = DiscoveryFingerprint.evidenceJson(verdict),
            lastStatusDetails = details,
            lastSeen = observedAtMs
        )
    }

    private val PRINTER_WORDING = listOf(
        "printer", "print server", "laserjet", "officejet", "deskjet", "pagewide",
        "imagerunner", "imageclass", "bizhub", "workcentre", "ecotank", "workforce",
        "pixma", "laserwriter", "kyocera", "lexmark", "xerox", "brother", "canon",
        "epson", "ricoh", "konica", "minolta", "sharp", "toshiba", "oki", "zebra"
    )

    private fun tagValue(xml: String, tag: String): String {
        val open = "<$tag>"
        val close = "</$tag>"
        val start = xml.indexOf(open, ignoreCase = true)
        if (start < 0) return ""
        val valueStart = start + open.length
        val end = xml.indexOf(close, valueStart, ignoreCase = true)
        if (end < 0) return ""
        return xml.substring(valueStart, end)
            .removePrefix("<![CDATA[")
            .removeSuffix("]]>")
            .trim()
    }
}

/**
 * The socket half: one bounded M-SEARCH over multicast, then a bounded fetch of each
 * description. Never throws; a failed search yields an empty list.
 */
object SsdpDiscovery {

    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val PRINTER_DEVICE_TYPE = "urn:schemas-upnp-org:device:Printer:1"
    private const val MAX_DESCRIPTION_BYTES = 32 * 1024

    suspend fun discover(
        context: Context,
        timeoutMs: Int = 2500,
        isCancelled: () -> Boolean = { false }
    ): List<PrinterDevice> = withContext(Dispatchers.IO) {
        val budget = timeoutMs.coerceIn(800, 4000)
        val multicastLock = acquireMulticastLock(context)
        try {
            val announcements = search(budget, isCancelled)
            if (announcements.isEmpty()) return@withContext emptyList()
            val observedAt = System.currentTimeMillis()
            announcements
                .filter { SsdpParsing.isFetchableLocation(it.location) }
                .mapNotNull { announcement ->
                    if (isCancelled()) return@withContext emptyList()
                    val host = SsdpParsing.hostOf(announcement.location)
                    if (host.isBlank()) return@mapNotNull null
                    val description = fetchDescription(announcement.location)
                    if (!SsdpParsing.looksLikePrinter(description, announcement.server)) return@mapNotNull null
                    SsdpParsing.toPrinterDevice(
                        SsdpDevice(host = host, announcement = announcement, description = description),
                        observedAt
                    )
                }
                .distinctBy { it.ip }
        } catch (error: Throwable) {
            android.util.Log.w("SsdpDiscovery", "SSDP search failed: ${error.message}")
            emptyList()
        } finally {
            runCatching { multicastLock?.release() }
        }
    }

    private fun search(budgetMs: Int, isCancelled: () -> Boolean): List<SsdpAnnouncement> {
        val found = linkedMapOf<String, SsdpAnnouncement>()
        DatagramSocket().use { socket ->
            socket.soTimeout = 400
            socket.broadcast = true
            val target = InetAddress.getByName(SSDP_ADDRESS)
            val queries = listOf(PRINTER_DEVICE_TYPE, "ssdp:all")
            queries.forEach { searchTarget ->
                val message = buildSearch(searchTarget).toByteArray(Charsets.US_ASCII)
                repeat(2) {
                    runCatching { socket.send(DatagramPacket(message, message.size, target, SSDP_PORT)) }
                }
            }
            val deadline = System.currentTimeMillis() + budgetMs
            val buffer = ByteArray(2048)
            while (System.currentTimeMillis() < deadline && !isCancelled()) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (timeout: SocketTimeoutException) {
                    continue
                }
                val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                val announcement = SsdpParsing.parseSearchResponse(raw) ?: continue
                if (!found.containsKey(announcement.location)) {
                    found[announcement.location] = announcement
                }
            }
        }
        return found.values.toList()
    }

    private fun buildSearch(searchTarget: String): String = buildString {
        append("M-SEARCH * HTTP/1.1\r\n")
        append("HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n")
        append("MAN: \"ssdp:discover\"\r\n")
        append("MX: 2\r\n")
        append("ST: $searchTarget\r\n")
        append("USER-AGENT: TolbaPrint/1.0 UPnP/1.1\r\n")
        append("\r\n")
    }

    private fun fetchDescription(location: String): SsdpDescription {
        return runCatching {
            val connection = (URL(location).openConnection() as HttpURLConnection).apply {
                connectTimeout = 1500
                readTimeout = 1500
                requestMethod = "GET"
                instanceFollowRedirects = false
                setRequestProperty("Accept", "text/xml, application/xml")
            }
            try {
                if (connection.responseCode !in 200..299) return@runCatching SsdpDescription()
                val text = connection.inputStream.use { stream ->
                    val bytes = stream.readNBytesCompat(MAX_DESCRIPTION_BYTES)
                    String(bytes, Charsets.UTF_8)
                }
                SsdpParsing.parseDescription(text)
            } finally {
                runCatching { connection.disconnect() }
            }
        }.getOrDefault(SsdpDescription())
    }

    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? = runCatching {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifi?.createMulticastLock("tolbaprint-ssdp")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }.getOrNull()

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (total < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }
}
