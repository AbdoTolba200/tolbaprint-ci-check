package com.mtolba.printerhubpro.printing

import org.json.JSONObject

/**
 * 32.3: layout capabilities the PRINTER reported, nothing else.
 *
 * Scaling: IPP print-scaling-supported. fit and auto-fit mean "fit", fill means "fill", none means "actual". "auto"
 * has no name in the engine's vocabulary and is dropped. IPP has no value for a custom percentage, so "custom" is
 * never in the set. If none of the reported values maps, scalings is null (not reported), not an empty set.
 *
 * Margins: media-bottom/left/right/top-margin-supported, integers in hundredths of a millimetre. The smallest
 * margin the printer can print to on every side is the largest of the four per-side minimums, rounded UP to a whole
 * mm so a request at that value is never smaller than what the printer allows. All four sides must be reported; a
 * partial answer gives null.
 * Pure. Written, not compiled, not run.
 */
object IppLayoutCapabilities {
    data class Layout(val scalings: List<String>?, val minMarginMm: Int?)

    private val sides = listOf("media-bottom-margin-supported", "media-left-margin-supported", "media-right-margin-supported", "media-top-margin-supported")

    fun from(attributes: List<Pair<String, String>>): Layout {
        fun tokens(name: String) = attributes.filter { it.first.equals(name, true) }
            .flatMap { it.second.split(',', ';', '\n', '[', ']', ' ') }.map { it.trim() }.filter { it.isNotEmpty() }
        val mapped = mapScalings(tokens("print-scaling-supported")) ?: emptyList()
        val perSide = sides.map { side ->
            tokens(side).mapNotNull { it.toIntOrNull() }.filter { it >= 0 }.minOrNull()
        }
        val margin = if (perSide.all { it != null }) {
            val hundredths = perSide.filterNotNull().max()
            (hundredths + 99) / 100
        } else null
        return Layout(mapped.takeIf { it.isNotEmpty() }, margin)
    }

    /**
     * The one place the printer's own keywords become the engine's names ("fit", "fill", "actual"). Keywords with
     * no name there ("auto") are not in the result, so the result is never used to say what the printer reported.
     * "fill" is the printer's own word for scaling up to the sheet and cropping what overflows, and the transport
     * already sends it (TransportOwnership maps "fill" to "fill"); dropping it here made a mode the device reports
     * unselectable, so a printer that reported only fill offered no scaling picker at all.
     * Null when nothing maps.
     */
    fun mapScalings(keywords: List<String>): List<String>? =
        keywords.mapNotNull {
            when (it.trim().lowercase()) {
                "fit", "auto-fit" -> "fit"
                "fill" -> "fill"
                "none" -> "actual"
                else -> null
            }
        }.distinct().takeIf { it.isNotEmpty() }

    /**
     * The scaling modes in the engine's names, derived from the printer's reported keywords
     * (ippScalingKeywordsReported, stored verbatim). A row written before that key existed still carries the older
     * mapped list (ippScalingsSupported) and is read from it until the next capability read replaces it.
     */
    fun storedScalings(capabilitiesJson: String): Set<String>? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        val raw = storedScalingKeywords(capabilitiesJson)
        if (raw != null) return mapScalings(raw)?.toSet()
        val arr = obj.optJSONArray("ippScalingsSupported") ?: return null
        val out = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
        return out.takeIf { it.isNotEmpty() }
    }

    /** The keywords exactly as the printer reported them, or null when this row never stored them. */
    fun storedScalingKeywords(capabilitiesJson: String): List<String>? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        val arr = obj.optJSONArray("ippScalingKeywordsReported") ?: return null
        val out = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        return out.takeIf { it.isNotEmpty() }
    }

    fun storedMinMarginMm(capabilitiesJson: String): Int? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        if (!obj.has("ippMinMarginMm") || obj.isNull("ippMinMarginMm")) return null
        return obj.optInt("ippMinMarginMm", -1).takeIf { it >= 0 }
    }
}
