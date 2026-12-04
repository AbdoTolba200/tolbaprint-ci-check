package com.mtolba.printerhubpro.printing

import org.json.JSONObject

/**
 * 32.3: layout capabilities the PRINTER reported, nothing else.
 *
 * Scaling: IPP print-scaling-supported. fit and auto-fit mean "fit"; none means "actual". "auto" and "fill" have no
 * name in the engine's vocabulary and are dropped. IPP has no value for a custom percentage, so "custom" is never in
 * the set. If none of the reported values maps, scalings is null (not reported), not an empty set.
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
        val mapped = tokens("print-scaling-supported").mapNotNull {
            when (it.lowercase()) {
                "fit", "auto-fit" -> "fit"
                "none" -> "actual"
                else -> null
            }
        }.distinct()
        val perSide = sides.map { side ->
            tokens(side).mapNotNull { it.toIntOrNull() }.filter { it >= 0 }.minOrNull()
        }
        val margin = if (perSide.all { it != null }) {
            val hundredths = perSide.filterNotNull().max()
            (hundredths + 99) / 100
        } else null
        return Layout(mapped.takeIf { it.isNotEmpty() }, margin)
    }

    fun storedScalings(capabilitiesJson: String): Set<String>? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        val arr = obj.optJSONArray("ippScalingsSupported") ?: return null
        val out = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
        return out.takeIf { it.isNotEmpty() }
    }

    fun storedMinMarginMm(capabilitiesJson: String): Int? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        if (!obj.has("ippMinMarginMm") || obj.isNull("ippMinMarginMm")) return null
        return obj.optInt("ippMinMarginMm", -1).takeIf { it >= 0 }
    }
}
