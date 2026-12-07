package com.mtolba.printerhubpro.scan

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONObject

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
     * 16/51: eSCL is normally on port 80 (or the _uscan port). The IPP port (631/9100/515) never
     * serves it, so the engine tries the given ports in order and answers the first real capability
     * answer, else the last failure reason. The read and the parse are both the engine's now
     * (escl::probe_first): Kotlin neither opens the socket nor decides what the XML means.
     */
    fun probeFirst(host: String, ports: List<Int>, timeoutMs: Int = 1500): Capabilities {
        val usable = ports.filter { it in 1..65535 }.distinct()
        return capabilitiesFromJson(JSONObject(RustNetBridge.esclCapabilities(host, usable, timeoutMs)))
    }

    /** The single-port read: the same engine call with one port, kept because callers use it. */
    fun probe(host: String, port: Int = 80, timeoutMs: Int = 1500): Capabilities =
        probeFirst(host, listOf(port), timeoutMs)

    /** 16/51: the parse of a capability document the caller already holds, decided in the engine. */
    fun parse(xml: String, sourceUrl: String): Capabilities =
        capabilitiesFromJson(JSONObject(RustNetBridge.esclCapabilitiesFromXml(xml, sourceUrl)))

    /**
     * The engine's capability answer as the Kotlin value the plan consumes. Every field is read by
     * name: a key renamed on the engine side arrives here as the field's default, so the seam test in
     * ScannerCapabilitySeamTest pins the actual JSON the engine returns rather than a hand-built one.
     */
    fun capabilitiesFromJson(json: JSONObject): Capabilities {
        return Capabilities(
            available = json.optBoolean("available", false),
            protocol = json.optString("protocol"),
            sourceUrl = json.optString("sourceUrl"),
            resolutionsDpi = json.optJSONArray("resolutionsDpi").intList(),
            colorModes = json.optJSONArray("colorModes").stringList(),
            pageSizes = json.optJSONArray("pageSizes").stringList(),
            flatbed = json.optBoolean("flatbed", false),
            adf = json.optBoolean("adf", false),
            duplex = json.optBoolean("duplex", false),
            reason = json.optString("reason"),
            colorModeTokens = json.optJSONArray("colorModeTokens").stringList(),
            supportedFormats = json.optJSONArray("supportedFormats").stringList(),
            platenMaxWidth = json.optInt("platenMaxWidth", 0),
            platenMaxHeight = json.optInt("platenMaxHeight", 0),
            adfMaxWidth = json.optInt("adfMaxWidth", 0),
            adfMaxHeight = json.optInt("adfMaxHeight", 0),
            adfDuplexer = json.optBoolean("adfDuplexer", false),
            feederCapacity = json.optInt("feederCapacity", 0),
            resolutionRange = json.optString("resolutionRange"),
            platenResolutions = sourceResolutionsFrom(json.optJSONObject("platenResolutions")),
            adfResolutions = sourceResolutionsFrom(json.optJSONObject("adfResolutions")),
            adfDuplexResolutions = sourceResolutionsFrom(json.optJSONObject("adfDuplexResolutions"))
        )
    }

    private fun sourceResolutionsFrom(json: JSONObject?): SourceResolutions {
        if (json == null) return SourceResolutions()
        return SourceResolutions(
            dpi = json.optJSONArray("dpi").intList(),
            range = json.optString("range")
        )
    }

    private fun org.json.JSONArray?.intList(): List<Int> {
        val array = this ?: return emptyList()
        return (0 until array.length()).map { index -> array.optInt(index) }
    }

    private fun org.json.JSONArray?.stringList(): List<String> {
        val array = this ?: return emptyList()
        return (0 until array.length()).map { index -> array.optString(index) }
    }
}
