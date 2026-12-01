package com.mtolba.printerhubpro.repo

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Locale

/**
 * Phase 4r (spec 5.1): every non-IPP way a printer can point at its OWN image.
 * Pure parsers (unit tested) plus two tiny bounded network helpers. Nothing
 * here decides trust: callers must pass each URL through the printer-local host
 * check and the decode validation in the visual builder, and label the result
 * "device", never as the exact model.
 *
 * Sources covered: mDNS TXT keys (representation / icon / adminurl), UPnP
 * device description iconList (found via unicast SSDP), and the printer web
 * landing page (link rel icon / apple-touch-icon / og:image / logo images).
 * WS-Discovery, SNMP and eSCL carry model STRINGS, not images; those feed the
 * catalog/online lookup through modelHint, not through this class.
 */
object DeviceIconSources {

    /** "k=v;k2=v2" as stored in PrinterDevice.endpointTxtRecords. Keys lowercased. */
    fun parseTxt(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        raw.split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) return@forEach
            val key = part.substring(0, idx).trim().lowercase(Locale.US)
            val value = part.substring(idx + 1).trim()
            if (key.isNotBlank() && value.isNotBlank() && key !in out) out[key] = value
        }
        return out
    }

    data class TxtHints(val imageUrls: List<String>, val pageUrls: List<String>)

    /** AirPrint `representation` and Bonjour `icon` are images; `adminurl` is a page to scan. */
    fun txtHints(txt: Map<String, String>): TxtHints {
        val images = listOf("representation", "icon").mapNotNull { txt[it] }
        val pages = listOf("adminurl").mapNotNull { txt[it] }
        return TxtHints(images, pages)
    }

    private val attrRegex = Regex("""([a-zA-Z][\w:-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val linkTag = Regex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val metaTag = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val imgTag = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)

    private fun attrs(tag: String): Map<String, String> =
        attrRegex.findAll(tag).associate {
            it.groupValues[1].lowercase(Locale.US) to
                (it.groupValues[2].ifEmpty { it.groupValues[3] })
        }

    /**
     * Image hrefs advertised by a printer landing page, best first:
     * apple-touch-icon, icon / shortcut icon, og:image, then <img> tags whose
     * src or alt mention "logo" (capped). Raw values; the caller resolves them.
     */
    fun htmlIconLinks(html: String): List<String> {
        if (html.isBlank()) return emptyList()
        val touch = mutableListOf<String>()
        val icons = mutableListOf<String>()
        val og = mutableListOf<String>()
        val logos = mutableListOf<String>()
        linkTag.findAll(html).forEach { m ->
            val a = attrs(m.value)
            val rel = a["rel"]?.lowercase(Locale.US).orEmpty()
            val href = a["href"].orEmpty().trim()
            if (href.isBlank()) return@forEach
            when {
                rel.contains("apple-touch-icon") -> touch += href
                rel.split(' ').any { it == "icon" } -> icons += href
            }
        }
        metaTag.findAll(html).forEach { m ->
            val a = attrs(m.value)
            val prop = (a["property"] ?: a["name"]).orEmpty().lowercase(Locale.US)
            val content = a["content"].orEmpty().trim()
            if (content.isNotBlank() && (prop == "og:image" || prop == "twitter:image")) og += content
        }
        imgTag.findAll(html).forEach { m ->
            val a = attrs(m.value)
            val src = a["src"].orEmpty().trim()
            val hint = (src + " " + a["alt"].orEmpty()).lowercase(Locale.US)
            if (src.isNotBlank() && hint.contains("logo") && logos.size < 2) logos += src
        }
        return (touch + icons + og + logos).distinct()
    }

    /** `<icon><url>/x.png</url><width>120</width>` entries, widest first. */
    fun upnpIconPaths(xml: String): List<String> {
        if (xml.isBlank()) return emptyList()
        val iconBlock = Regex("""<icon>(.*?)</icon>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val urlTag = Regex("""<url>\s*(.*?)\s*</url>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val widthTag = Regex("""<width>\s*(\d+)\s*</width>""", RegexOption.IGNORE_CASE)
        return iconBlock.findAll(xml).mapNotNull { block ->
            val url = urlTag.find(block.groupValues[1])?.groupValues?.get(1)?.trim().orEmpty()
            if (url.isBlank()) null
            else url to (widthTag.find(block.groupValues[1])?.groupValues?.get(1)?.toIntOrNull() ?: 0)
        }.sortedByDescending { it.second }.map { it.first }.distinct().toList()
    }

    fun upnpUrlBase(xml: String): String =
        Regex("""<URLBase>\s*(.*?)\s*</URLBase>""", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1).orEmpty()

    /** LOCATION header values of an SSDP reply. */
    fun ssdpLocations(response: String): List<String> =
        response.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("location:", ignoreCase = true) }
            .map { it.substringAfter(':').trim() }
            .filter { it.isNotBlank() }
            .toList()

    /** Absolute http(s) URL for [ref] relative to [base]; null when unresolvable. */
    fun resolve(base: String, ref: String): String? {
        val r = ref.trim()
        if (r.isBlank() || r.startsWith("data:", ignoreCase = true)) return null
        return runCatching { URI(base).resolve(URI(r.replace(" ", "%20"))).toString() }.getOrNull()
            ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    // ---- bounded network helpers (callers pass printer-local URLs only) ----

    /** Plain-HTTP text fetch: no redirects, size capped, short timeouts. Null on any failure. */
    fun fetchText(url: String, timeoutMs: Int, maxBytes: Int = 200_000): String? = runCatching {
        if (!url.startsWith("http://", ignoreCase = true)) return null
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = false
            requestMethod = "GET"
            setRequestProperty("User-Agent", "TolbaPrint/4r")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val buf = java.io.ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val chunk = ByteArray(4096)
                while (buf.size() < maxBytes) {
                    val n = input.read(chunk)
                    if (n <= 0) break
                    buf.write(chunk, 0, minOf(n, maxBytes - buf.size()))
                }
            }
            buf.toString(Charsets.UTF_8.name())
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /** Unicast SSDP M-SEARCH straight at the printer; returns LOCATION URLs (empty if it does not answer). */
    fun ssdpUnicastLocations(host: String, timeoutMs: Int): List<String> = runCatching {
        val request = ("M-SEARCH * HTTP/1.1\r\nHOST: $host:1900\r\nMAN: \"ssdp:discover\"\r\n" +
            "MX: 1\r\nST: upnp:rootdevice\r\n\r\n").toByteArray(Charsets.US_ASCII)
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            socket.send(DatagramPacket(request, request.size, InetAddress.getByName(host), 1900))
            val buf = ByteArray(2048)
            val packet = DatagramPacket(buf, buf.size)
            socket.receive(packet)
            ssdpLocations(String(packet.data, 0, packet.length, Charsets.US_ASCII))
        }
    }.getOrElse { emptyList() }
}
