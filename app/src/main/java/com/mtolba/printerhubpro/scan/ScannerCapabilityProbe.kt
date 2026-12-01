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
        val reason: String,
        // Phase 16: structured values read from real eSCL elements (empty/0 = not advertised).
        val colorModeTokens: List<String> = emptyList(),
        val supportedFormats: List<String> = emptyList(),
        val platenMaxWidth: Int = 0,
        val platenMaxHeight: Int = 0,
        val adfMaxWidth: Int = 0,
        val adfMaxHeight: Int = 0,
        val adfDuplexer: Boolean = false,
        val feederCapacity: Int = 0,
        /**
         * The published resolution range as "min-max-step" (or "min-max" when the step is 1), or "" when
         * the scanner publishes a list instead. X and Y are intersected: a dpi outside either is not
         * offered.
         */
        val resolutionRange: String = ""
    )

    /**
     * Phase 16: eSCL is normally on port 80 (or the _uscan port). The IPP port
     * (631/9100/515) never serves it, so try the given ports in order and
     * return the first real answer, else the last failure reason.
     */
    fun probeFirst(host: String, ports: List<Int>, timeoutMs: Int = 1500): Capabilities {
        var last = unavailable("HOST_MISSING")
        for (port in ports.filter { it in 1..65535 }.distinct()) {
            val caps = probe(host, port, timeoutMs)
            if (caps.available) return caps
            last = caps
        }
        return last
    }

    private fun block(xml: String, tag: String): String =
        Regex("""<(?:\w+:)?$tag>(.*?)</(?:\w+:)?$tag>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(xml)?.groupValues?.get(1).orEmpty()

    private fun values(xml: String, tag: String): List<String> =
        Regex("""<(?:\w+:)?$tag>\s*([^<]+?)\s*</(?:\w+:)?$tag>""", RegexOption.IGNORE_CASE)
            .findAll(xml).map { it.groupValues[1] }.distinct().toList()

    private fun intOf(xml: String, tag: String): Int = values(xml, tag).firstOrNull()?.toIntOrNull() ?: 0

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
            reason = "ScannerCapabilities response received",
            colorModeTokens = values(text, "ColorMode"),
            supportedFormats = (values(text, "DocumentFormat") + values(text, "DocumentFormatExt")).distinct(),
            platenMaxWidth = intOf(block(text, "PlatenInputCaps"), "MaxWidth"),
            platenMaxHeight = intOf(block(text, "PlatenInputCaps"), "MaxHeight"),
            adfMaxWidth = intOf(block(text, "AdfSimplexInputCaps"), "MaxWidth"),
            adfMaxHeight = intOf(block(text, "AdfSimplexInputCaps"), "MaxHeight"),
            adfDuplexer = text.contains("AdfDuplexInputCaps", true) || text.contains("<AdfDuplex>true", true) ||
                Regex("""<(?:\w+:)?AdfDuplex>\s*true""", RegexOption.IGNORE_CASE).containsMatchIn(text),
            feederCapacity = intOf(text, "FeederCapacity"),
            resolutionRange = resolutionRangeOf(text)
        )
    }

    /**
     * Reads the X and Y ResolutionRange blocks, intersects them (the higher min, the lower max, the
     * coarser step) and renders "min-max-step". Empty when the scanner publishes no range.
     */
    private fun resolutionRangeOf(text: String): String {
        val x = axisRange(text, "XResolutionRange")
        val y = axisRange(text, "YResolutionRange")
        val chosen = when {
            x != null && y != null -> Triple(maxOf(x.first, y.first), minOf(x.second, y.second), maxOf(x.third, y.third))
            x != null -> x
            y != null -> y
            else -> null
        } ?: return ""
        val (min, max, step) = chosen
        if (min <= 0 || max < min || step <= 0) return ""
        return if (step == 1) "$min-$max" else "$min-$max-$step"
    }

    private fun axisRange(text: String, element: String): Triple<Int, Int, Int>? {
        val block = Regex(
            "<(?:\\w+:)?$element[^>]*>(.*?)</(?:\\w+:)?$element>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(text)?.groupValues?.getOrNull(1) ?: return null
        val min = intOf(block, "Min").takeIf { it > 0 } ?: return null
        val max = intOf(block, "Max").takeIf { it > 0 } ?: return null
        val step = intOf(block, "Step").takeIf { it > 0 } ?: 1
        return Triple(min, max, step)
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
