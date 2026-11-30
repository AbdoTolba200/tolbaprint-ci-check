package com.mtolba.printerhubpro.scan

import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Truthful eSCL/AirScan capability probe. It never treats _uscan discovery
 * metadata alone as scanner availability. */
object ScannerCapabilityProbe {
    data class Capabilities(
        val available: Boolean,
        val protocol: String,
        val sourceUrl: String,
        val resolutionsDpi: List<Int>,
        val colorModes: List<String>,
        val pageSizes: List<String>,
        val flatbed: Boolean,
        val adf: Boolean,
        val duplex: Boolean,
        val reason: String
    )

    fun probe(host: String, port: Int = 80, timeoutMs: Int = 1500): Capabilities {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return unavailable("HOST_MISSING")
        val safePort = port.coerceIn(1, 65535)
        val url = "http://$cleanHost:$safePort/eSCL/ScannerCapabilities"
        return runCatching {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs.coerceIn(250, 10_000)
                readTimeout = timeoutMs.coerceIn(250, 10_000)
                requestMethod = "GET"
                setRequestProperty("Accept", "application/xml,text/xml")
                instanceFollowRedirects = false
            }
            try {
                val response = connection
                if (response.responseCode !in 200..299) return@runCatching unavailable("HTTP_${response.responseCode}")
                parse(response.inputStream.bufferedReader().use { it.readText() }, url)
            } finally {
                connection.disconnect()
            }
        }.getOrElse { unavailable(it.javaClass.simpleName.uppercase(Locale.US)) }
    }

    fun parse(xml: String, sourceUrl: String): Capabilities {
        val text = xml.trim()
        if (text.isBlank()) return unavailable("EMPTY_RESPONSE")
        val resolutions = Regex(
            """<(?:\w+:)?(?:DiscreteResolution|Resolution)[^>]*>\s*(?:<(?:\w+:)?XResolution>)?(\d+)""",
            RegexOption.IGNORE_CASE
        )
            .findAll(text).mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }.distinct().sorted().toList()
        val modes = listOf("BlackAndWhite", "Grayscale", "Color", "RGB", "Gray")
            .filter { text.contains(it, ignoreCase = true) }
        val sizes = listOf("A4", "A5", "Letter", "Legal")
            .filter { text.contains(it, ignoreCase = true) }
        val adf = text.contains("Adf", true) || text.contains("Feeder", true)
        val flatbed = text.contains("Flatbed", true)
        val duplex = text.contains("Duplex", true) || text.contains("TwoSided", true)
        return Capabilities(
            available = true,
            protocol = "eSCL/AirScan",
            sourceUrl = sourceUrl,
            resolutionsDpi = resolutions,
            colorModes = modes,
            pageSizes = sizes,
            flatbed = flatbed,
            adf = adf,
            duplex = duplex,
            reason = "ScannerCapabilities response received"
        )
    }

    private fun unavailable(reason: String) = Capabilities(
        available = false,
        protocol = "",
        sourceUrl = "",
        resolutionsDpi = emptyList(),
        colorModes = emptyList(),
        pageSizes = emptyList(),
        flatbed = false,
        adf = false,
        duplex = false,
        reason = reason
    )
}
