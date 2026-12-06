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
    /**
     * [numberUp] is number-up-supported exactly as reported: the set of sheets-per-side values the printer
     * says it takes. Null means it said nothing, which is not the same as refusing every value - silence is
     * not a refusal, and a picker built on null must offer nothing rather than a greyed control.
     */
    data class Layout(val scalings: List<String>?, val minMarginMm: Int?, val numberUp: List<Int>? = null)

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
        val numberUp = tokens("number-up-supported").mapNotNull { it.toIntOrNull() }
            .filter { it > 0 }.distinct().sorted().takeIf { it.isNotEmpty() }
        return Layout(mapped.takeIf { it.isNotEmpty() }, margin, numberUp)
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

    /**
     * 6.19: number-up-supported as the printer reported it, or null when it said nothing.
     *
     * Stored under ippNumberUpSupported by the capability read, on the same rule as the layout keys: a
     * report that mentions the attribute replaces the stored list, a report that says nothing leaves the
     * last thing the printer said in place. That means a printer that once advertised 4 keeps offering it
     * until a later read reports a different set - the alternative, clearing on silence, would let one
     * empty response erase a true capability.
     */
    fun storedNumberUp(capabilitiesJson: String): List<Int>? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        val arr = obj.optJSONArray("ippNumberUpSupported") ?: return null
        val out = (0 until arr.length()).map { arr.optInt(it, 0) }.filter { it > 0 }.distinct().sorted()
        return out.takeIf { it.isNotEmpty() }
    }

    /**
     * 6.19: whether the n-up picker may be offered. AVAILABLE only where the printer advertised values;
     * UNKNOWN where it said nothing, because the app cannot tell a printer that takes 2-up from one that
     * refuses it and must not sound certain in either direction.
     */
    fun numberUpAvailability(capabilitiesJson: String): OptionAvailability =
        if (storedNumberUp(capabilitiesJson) != null) OptionAvailability.AVAILABLE else OptionAvailability.UNKNOWN

    fun storedMinMarginMm(capabilitiesJson: String): Int? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        if (!obj.has("ippMinMarginMm") || obj.isNull("ippMinMarginMm")) return null
        return obj.optInt("ippMinMarginMm", -1).takeIf { it >= 0 }
    }
}
