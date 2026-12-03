package com.mtolba.printerhubpro.network

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.Locale

/**
 * §51.11: SSDP is the one place a printer often names its manufacturer and model without
 * being asked anything. This reader sends the standard search (§51.18: a read-only
 * discovery request, never a print command), parses what comes back, and leaves the
 * judgement to the fingerprint.
 *
 * Nothing here decides that a host is a printer. It reports the fields it read and where
 * they came from; the evidence layer decides what they are worth.
 */
object SsdpReader {

    const val MULTICAST_HOST = "239.255.255.250"
    const val MULTICAST_PORT = 1900

    data class SsdpDevice(
        val host: String,
        val location: String = "",
        val serviceType: String = "",
        val usn: String = "",
        val server: String = "",
        /** Manufacturer from the device description, when it was read. */
        val manufacturer: String = "",
        /** Model name from the device description, when it was read. */
        val modelName: String = ""
    ) {
        /** The UPnP device type, which is what §51.11 calls the device type. */
        val deviceType: String
            get() = when {
                serviceType.contains(":device:", ignoreCase = true) ->
                    serviceType.substringAfter(":device:", "").substringBefore(':').trim()
                else -> serviceType.trim()
            }
    }

    /** The search request. No document bytes, no print command. */
    fun searchRequest(): ByteArray =
        ("M-SEARCH * HTTP/1.1\r\n" +
            "HOST: $MULTICAST_HOST:$MULTICAST_PORT\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: 2\r\n" +
            "ST: ssdp:all\r\n\r\n").toByteArray(Charsets.US_ASCII)

    /**
     * One response datagram, as headers. Returns null when it is not an SSDP response at
     * all, so a stray packet on the port cannot become a device.
     */
    fun parseResponse(text: String, fromHost: String = ""): SsdpDevice? {
        val head = text.trimStart()
        if (!head.startsWith("HTTP/1.1 200", ignoreCase = true) && !head.startsWith("NOTIFY", ignoreCase = true)) {
            return null
        }
        val headers = head.split("\r\n", "\n")
            .mapNotNull { line ->
                val index = line.indexOf(':')
                if (index <= 0) null
                else line.substring(0, index).trim().lowercase(Locale.US) to line.substring(index + 1).trim()
            }
            .toMap()
        val location = headers["location"].orEmpty()
        val host = locationHost(location).ifBlank { fromHost }
        if (host.isBlank()) return null
        return SsdpDevice(
            host = host,
            location = location,
            serviceType = headers["st"].orEmpty().ifBlank { headers["nt"].orEmpty() },
            usn = headers["usn"].orEmpty(),
            server = headers["server"].orEmpty()
        )
    }

    /** The host part of a LOCATION url, or empty when it is not a usable url. */
    fun locationHost(location: String): String =
        runCatching { URI(location.trim()).host.orEmpty() }.getOrDefault("")

    /**
     * Manufacturer and model name out of a UPnP device description. Empty when the element
     * is absent; values are unescaped and trimmed, never guessed.
     */
    fun identityFromDescription(xml: String): Pair<String, String> {
        val manufacturer = elementText(xml, "manufacturer")
        val modelName = elementText(xml, "modelName").ifBlank { elementText(xml, "modelNumber") }
        return manufacturer to modelName
    }

    private fun elementText(xml: String, name: String): String {
        val match = Regex("<$name(?:\\s[^>]*)?>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml)
            ?: return ""
        return unescape(match.groupValues[1]).trim()
    }

    private fun unescape(value: String): String = value
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    /**
     * Sends the search and collects answers for [timeoutMs]. Bounded: at most [limit]
     * devices, and the socket always closes. An empty list is a normal outcome on a
     * network that refuses multicast, and it is not evidence that nothing is there.
     */
    fun discover(timeoutMs: Int = 900, limit: Int = 8): List<SsdpDevice> {
        val safeTimeout = timeoutMs.coerceIn(200, 2000)
        val found = LinkedHashMap<String, SsdpDevice>()
        val socket = runCatching { DatagramSocket() }.getOrNull() ?: return emptyList()
        return try {
            socket.soTimeout = 150
            socket.reuseAddress = true
            val target = InetSocketAddress(InetAddress.getByName(MULTICAST_HOST), MULTICAST_PORT)
            val request = searchRequest()
            socket.send(DatagramPacket(request, request.size, target))
            val deadline = System.currentTimeMillis() + safeTimeout
            val buffer = ByteArray(2048)
            while (System.currentTimeMillis() < deadline && found.size < limit) {
                val packet = DatagramPacket(buffer, buffer.size)
                if (!runCatching { socket.receive(packet); true }.getOrDefault(false)) continue
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                val device = parseResponse(text, packet.address?.hostAddress.orEmpty()) ?: continue
                found.putIfAbsent(device.host, device)
            }
            found.values.toList()
        } catch (error: Exception) {
            found.values.toList()
        } finally {
            runCatching { socket.close() }
        }
    }
}
