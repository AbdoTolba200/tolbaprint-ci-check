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
         * offered. [ScanBounds.RANGE_NONE] means the axes share no value at all.
         */
        val resolutionRange: String = "",
        /** 16a7: what the flatbed publishes, when it publishes its own resolutions. */
        val platenResolutions: SourceResolutions = SourceResolutions(),
        /** 16a7: what the ADF publishes, when it publishes its own resolutions. */
        val adfResolutions: SourceResolutions = SourceResolutions(),
        /** 16a8: what the ADF duplexer publishes, when it publishes its own resolutions. */
        val adfDuplexResolutions: SourceResolutions = SourceResolutions()
    ) {
        /**
         * 16a7: what the input source this job uses actually offers. Platen and ADF can differ, and
         * asking the platen's values of the feeder is how a scan gets refused by the device after the
         * paper has already moved. A duplex job prefers the duplexer's own block when the scanner
         * publishes one.
         *
         * A source with no resolution block of its own falls back to the document-wide values, which
         * are the ones the platen publishes: a scanner that splits its capabilities by source always
         * has a platen block, and one that does not publishes a single document-wide range.
         */
        fun resolutionsFor(useAdf: Boolean, duplex: Boolean = false): SourceResolutions {
            val source = when {
                useAdf && duplex && !adfDuplexResolutions.isEmpty -> adfDuplexResolutions
                useAdf -> adfResolutions
                else -> platenResolutions
            }
            return if (source.isEmpty) SourceResolutions(resolutionsDpi, resolutionRange) else source
        }
    }

    /**
     * 16a7: the resolutions one input source publishes. A scanner may publish a discrete list, a range,
     * or both; [range] is rendered from the values both axes offer.
     */
    data class SourceResolutions(
        val dpi: List<Int> = emptyList(),
        /** "min-max", "min-max-step", [ScanBounds.RANGE_NONE], or "" when no range is published. */
        val range: String = ""
    ) {
        val isEmpty: Boolean get() = dpi.isEmpty() && range.isBlank()
    }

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
            resolutionRange = documentResolutions(text).range,
            platenResolutions = sourceResolutions(block(text, "PlatenInputCaps")),
            adfResolutions = sourceResolutions(adfBlock(text)),
            adfDuplexResolutions = sourceResolutions(block(text, "AdfDuplexInputCaps"))
        )
    }

    /** The ADF's capability block. Simplex first: a duplexer publishes both. */
    private fun adfBlock(text: String): String =
        block(text, "AdfSimplexInputCaps").ifBlank { block(text, "AdfInputCaps") }

    /** The document-wide range, for a scanner that publishes no per-source resolutions. */
    private fun documentResolutions(text: String): SourceResolutions {
        val offered = offeredValues(text) ?: return SourceResolutions()
        if (offered.isEmpty()) return SourceResolutions(emptyList(), ScanBounds.RANGE_NONE)
        return SourceResolutions(emptyList(), renderRange(offered))
    }

    /**
     * 16a7: the resolutions one input source publishes. A discrete list is read as-is. A range is
     * turned into the values it actually offers, so a range that is not a regular progression is
     * reported as a list rather than as a step it does not have.
     */
    private fun sourceResolutions(block: String): SourceResolutions {
        if (block.isBlank()) return SourceResolutions()
        val discrete = DISCRETE_RESOLUTION.findAll(block)
            .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }
            .distinct().sorted().toList()
        val offered = offeredValues(block) ?: return SourceResolutions(discrete, "")
        if (offered.isEmpty()) return SourceResolutions(discrete, ScanBounds.RANGE_NONE)
        // Two progressions intersect on one progression or on nothing, so this always renders.
        return SourceResolutions(discrete, renderRange(offered))
    }

    private val DISCRETE_RESOLUTION = Regex(
        "<(?:\\w+:)?(?:DiscreteResolution|Resolution)[^>]*>\\s*(?:<(?:\\w+:)?XResolution>)?(\\d+)",
        RegexOption.IGNORE_CASE
    )

    /**
     * 16a7: the values both axes offer. Testing candidates is the only correct intersection:
     * X 100-600 step 100 and Y 150-600 step 150 share 300 and 600 only, while intersecting the min,
     * max and step by arithmetic would claim 150 and 450 as well.
     *
     * 16a8: the candidates are generated from the coarser axis and stopped at
     * [ScanBounds.MAX_PUBLISHED_DPI], never walked over `min..max`. A LAN device that publishes
     * `Max 2000000000` used to make this allocate two billion integers while only reading
     * capabilities.
     */
    private fun offeredValues(block: String): List<Int>? {
        val x = axisRange(block, "XResolutionRange")
        val y = axisRange(block, "YResolutionRange")
        if (x == null && y == null) return null
        val driver = listOfNotNull(x, y).maxByOrNull { it.step } ?: return null
        val other = if (driver === x) y else x
        val high = minOf(driver.max, ScanBounds.MAX_PUBLISHED_DPI)
        return generateSequence(driver.min) { it + driver.step }
            .takeWhile { it <= high }
            .filter { v -> other == null || other.offers(v) }
            .toList()
    }

    /**
     * Renders a progression as "min-max" or "min-max-step". The blank branch is a guard, not a path:
     * the intersection of two progressions is itself a progression, so the caller only ever sees a
     * rendered range or [ScanBounds.RANGE_NONE].
     */
    private fun renderRange(values: List<Int>): String {
        if (values.isEmpty()) return ""
        if (values.size == 1) return "${values[0]}-${values[0]}"
        val step = values[1] - values[0]
        if (step <= 0 || values.zipWithNext().any { (a, b) -> b - a != step }) return ""
        return if (step == 1) "${values.first()}-${values.last()}" else "${values.first()}-${values.last()}-$step"
    }

    private data class AxisRange(val min: Int, val max: Int, val step: Int) {
        fun offers(value: Int): Boolean = value in min..max && (value - min) % step == 0
    }

    private fun axisRange(text: String, element: String): AxisRange? {
        val body = Regex(
            "<(?:\\w+:)?$element[^>]*>(.*?)</(?:\\w+:)?$element>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(text)?.groupValues?.getOrNull(1) ?: return null
        val min = intOf(body, "Min").takeIf { it > 0 } ?: return null
        val max = intOf(body, "Max").takeIf { it > 0 } ?: return null
        val step = intOf(body, "Step").takeIf { it > 0 } ?: 1
        return AxisRange(min, max, step)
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
