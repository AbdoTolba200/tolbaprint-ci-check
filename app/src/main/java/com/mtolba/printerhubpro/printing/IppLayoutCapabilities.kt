package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONArray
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
    data class Layout(
        val scalings: List<String>?,
        val minMarginMm: Int?,
        val numberUp: List<Int>? = null,
        /**
         * 6.20: borderless, from the same four margins and by the engine's own rule
         * (ipp_extractor::borderless_from): every edge reported and every edge zero is true, every edge
         * reported with one non-zero edge is false, and a printer that did not report all four is null.
         * Null is unknown - it is never read as "cannot print borderless".
         */
        val borderless: Boolean? = null,
        /**
         * 6.27: collation, from multiple-document-handling-supported. True only when the printer listed
         * separate-documents-collated-copies; false when it listed the attribute without that keyword;
         * null when it did not list the attribute at all, because a printer that said nothing about
         * collation has refused nothing and the rule must stay silent.
         */
        val collation: Boolean? = null
    )

    /**
     * The scaling, margin and borderless rules are the engine's (§32.3, §6.20), read from the same
     * four margin attributes by ipp.rs's layout_capabilities_from. Throws
     * [DiscoveryChannelUnavailable] when the engine is not loaded: an empty layout would say the
     * printer reported no scaling and no margin, which is a fact about nothing.
     */
    fun from(attributes: List<Pair<String, String>>): Layout {
        val answer = JSONObject(RustNetBridge.ippLayoutCapabilities(attributes))
        val array = answer.optJSONArray("scalings")
        val scalings = array?.let { rows ->
            (0 until rows.length()).map { rows.optString(it) }.filter { it.isNotBlank() }
        }?.takeIf { it.isNotEmpty() }
        val margin = if (answer.isNull("minMarginMm")) null else answer.optInt("minMarginMm")
        val borderless = if (answer.isNull("borderless")) null else answer.getBoolean("borderless")
        return Layout(scalings, margin, numberUpFrom(attributes), borderless, collationFrom(attributes))
    }

    /**
     * 6.19: number-up-supported as reported, or null when the printer said nothing. This one stays
     * Kotlin on purpose: the engine's layout answer does not carry it yet, and the rows already
     * stored on phones were written from this rule.
     */
    fun numberUpFrom(attributes: List<Pair<String, String>>): List<Int>? {
        fun tokens(name: String) = attributes.filter { it.first.equals(name, true) }
            .flatMap { it.second.split(',', ';', '\n', '[', ']', ' ') }.map { it.trim() }.filter { it.isNotEmpty() }
        return tokens("number-up-supported").mapNotNull { it.toIntOrNull() }
            .filter { it > 0 }.distinct().sorted().takeIf { it.isNotEmpty() }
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

    /** The key that records the one-time Get-Printer-Attributes read the pages-per-sheet picker is built from. */
    const val NUMBER_UP_CHECKED_KEY = "ippNumberUpCheckedAt"

    /**
     * 8.39 / 6.19: whether the app still has to ask this printer which pages-per-side values it takes.
     *
     * True while the row holds no number-up evidence and no read has been attempted. The marker is its own
     * key, written by the same read, so a printer that answers with silence is asked once and then left
     * alone instead of costing a round trip on every setup screen. An unreadable row counts as "ask":
     * malformed JSON is evidence of nothing.
     */
    fun needsNumberUpRead(capabilitiesJson: String): Boolean {
        if (storedNumberUp(capabilitiesJson) != null) return false
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return true
        return !obj.has(NUMBER_UP_CHECKED_KEY)
    }

    /**
     * 8.39 / 6.19: the same row with the attempt recorded, every other key untouched. Written whether the
     * printer named its values or said nothing, so the read stays a one-time cost per printer.
     */
    fun withNumberUpChecked(capabilitiesJson: String, at: Long): String {
        val obj = runCatching {
            if (capabilitiesJson.isBlank()) JSONObject() else JSONObject(capabilitiesJson)
        }.getOrElse { JSONObject() }
        obj.put(NUMBER_UP_CHECKED_KEY, at)
        return obj.toString()
    }

    fun storedMinMarginMm(capabilitiesJson: String): Int? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        if (!obj.has("ippMinMarginMm") || obj.isNull("ippMinMarginMm")) return null
        return obj.optInt("ippMinMarginMm", -1).takeIf { it >= 0 }
    }

    /**
     * 6.20: what a capability read stored about borderless, or null when this row never stored it. Null is
     * unknown: a printer whose margins were never read has not refused anything.
     */
    /**
     * 6.27: collation from the printer's own keyword list. One keyword, no enum mapping: IPP names the
     * collated handling exactly, so there is nothing here to guess at.
     *
     * Null is "the printer did not list multiple-document-handling-supported at all". An attribute that
     * is present with an empty value is the same silence, not a refusal.
     */
    fun collationFrom(attributes: List<Pair<String, String>>): Boolean? {
        val raw = attributes.firstOrNull { it.first.trim().equals("multiple-document-handling-supported", true) }
            ?.second?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val keywords = raw.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        if (keywords.isEmpty()) return null
        return keywords.any { it.equals("separate-documents-collated-copies", true) }
    }

    /** 6.27: what a capability read stored about collation, or null when this row never stored it. */
    fun storedCollationSupported(capabilitiesJson: String): Boolean? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        if (!obj.has("ippCollationSupported") || obj.isNull("ippCollationSupported")) return null
        return obj.optBoolean("ippCollationSupported")
    }

    fun storedBorderlessSupported(capabilitiesJson: String): Boolean? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        if (!obj.has("ippBorderlessSupported") || obj.isNull("ippBorderlessSupported")) return null
        return obj.optBoolean("ippBorderlessSupported")
    }

    /**
     * 6.20/32.3: the blob a capability read leaves behind, given what the printer reported. Pure, so the
     * keys this store writes can be asserted without a database. Null means there is nothing to write: a
     * printer that said nothing about any of these leaves its record alone, because silence is not a
     * refusal and must never erase a true capability.
     *
     * The stored form is the printer's own keywords where IPP has them. The engine-name set is derived on
     * read ([storedScalings]), and the older mapped list is removed when the keywords are written.
     */
    fun withLayout(
        existing: String,
        layout: Layout,
        rawScalingKeywords: List<String>?,
        rawMediaKeywords: List<String>?,
        verifiedAt: Long
    ): String? {
        if (layout.scalings == null && layout.minMarginMm == null && rawScalingKeywords == null &&
            layout.numberUp == null && rawMediaKeywords == null && layout.borderless == null &&
            layout.collation == null
        ) return null
        val obj = runCatching {
            if (existing.isBlank()) JSONObject() else JSONObject(existing)
        }.getOrElse { JSONObject() }
        rawScalingKeywords?.let {
            obj.put("ippScalingKeywordsReported", JSONArray(it))
            obj.remove("ippScalingsSupported")
        }
        layout.minMarginMm?.let { obj.put("ippMinMarginMm", it) }
        // 6.3: replaced only by a newer report that mentions media. A printer that said nothing about
        // media leaves the stored list alone, so silence never erases a true capability.
        rawMediaKeywords?.let { obj.put(ReportedMediaSizes.STORAGE_KEY, JSONArray(it)) }
        // 6.19: the n-up values the printer advertised, replaced only by a newer report that mentions them.
        layout.numberUp?.let { obj.put("ippNumberUpSupported", JSONArray(it)) }
        // 6.20: written only when all four margins were reported, so a silent device keeps null - unknown,
        // not "cannot print borderless".
        layout.borderless?.let { obj.put("ippBorderlessSupported", it) }
        // 6.27: written only when the printer listed the attribute, so a silent device keeps null and the
        // collation rule stays silent with it.
        layout.collation?.let { obj.put("ippCollationSupported", it) }
        obj.put("ippLayoutSource", "IPP_GET_PRINTER_ATTRIBUTES")
        obj.put("ippLayoutVerifiedAt", verifiedAt)
        return obj.toString()
    }
}
