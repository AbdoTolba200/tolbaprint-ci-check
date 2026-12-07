package com.mtolba.printerhubpro.printing

import org.json.JSONArray
import org.json.JSONObject

/**
 * 31.7: the consumables an IPP printer reports about itself, read from a Get-Printer-Attributes answer.
 *
 * IPP says which markers exist and what they are: marker-levels (0-100, or -1 unknown and -2 no value),
 * marker-colors (a #RRGGBB value, or "none" for a marker with no colour such as a waste bottle),
 * marker-names (the model's own cartridge name) and marker-types (toner, ink, drum, fuser, waste-toner...).
 * Nothing in the tree read any of them before this file, so a printer that reports its consumables only over
 * IPP was shown as "not reported" while it was answering the question.
 *
 * Nothing here is inferred: a level outside 0-100 is not a level and is dropped rather than clamped, and a
 * marker whose type the printer did not name is OTHER, never INK.
 *
 * Pure apart from the JSON it reads and writes. Written, not compiled, not run.
 */
object IppMarkerSupplies {
    /** capabilitiesJson key holding what the last answer said, so the decision engine can read it later. */
    const val KEY = "ippMarkerSupplies"

    /** capabilitiesJson key holding when that answer was read. */
    const val VERIFIED_AT_KEY = "ippMarkerSuppliesVerifiedAt"

    private const val SOURCE = "IPP_GET_PRINTER_ATTRIBUTES"

    private val COLOUR_CHANNELS = mapOf(
        "#000000" to "K",
        "#00FFFF" to "C",
        "#FF00FF" to "M",
        "#FFFF00" to "Y"
    )

    /**
     * The markers [attributes] reports, in the order the printer listed them, or null when it reported no
     * usable marker-levels at all - which is not the same as reporting none.
     */
    fun from(attributes: List<Pair<String, String>>): List<ReportedSupply>? {
        val levels = values(attributes, "marker-levels")
        if (levels.isEmpty()) return null
        val colors = values(attributes, "marker-colors")
        val names = values(attributes, "marker-names")
        val types = values(attributes, "marker-types")
        val out = mutableListOf<ReportedSupply>()
        for (index in levels.indices) {
            val level = levels[index].trim().toIntOrNull() ?: continue
            if (level !in 0..100) continue
            val name = names.getOrNull(index)?.trim().orEmpty()
            val color = colors.getOrNull(index)?.trim().orEmpty()
            out += ReportedSupply(
                channel = channel(color, name, index),
                kind = kind(types.getOrNull(index)),
                levelPercent = level,
                source = SOURCE,
                name = name.takeIf { it.isNotEmpty() }
            )
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /** Stores [supplies] into [existing] capabilitiesJson; null when there is nothing to store. */
    fun withMarkers(existing: String, supplies: List<ReportedSupply>?, verifiedAtMs: Long): String? {
        if (supplies.isNullOrEmpty()) return null
        val root = runCatching { JSONObject(existing.ifBlank { "{}" }) }.getOrElse { JSONObject() }
        val array = JSONArray()
        supplies.forEach { supply ->
            val entry = JSONObject()
            entry.put("channel", supply.channel)
            entry.put("kind", supply.kind.name)
            entry.put("level", supply.levelPercent ?: -1)
            supply.name?.let { entry.put("name", it) }
            array.put(entry)
        }
        root.put(KEY, array)
        root.put(VERIFIED_AT_KEY, verifiedAtMs)
        return root.toString()
    }

    /** What a stored capabilitiesJson holds, or null when no marker answer was ever stored. */
    fun stored(capabilitiesJson: String): List<ReportedSupply>? {
        val root = runCatching { JSONObject(capabilitiesJson.ifBlank { "{}" }) }.getOrNull() ?: return null
        val array = root.optJSONArray(KEY) ?: return null
        val out = mutableListOf<ReportedSupply>()
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val channel = entry.optString("channel").trim()
            if (channel.isEmpty()) continue
            out += ReportedSupply(
                channel = channel,
                kind = kind(entry.optString("kind")),
                levelPercent = entry.optInt("level", -1).takeIf { it in 0..100 },
                source = SOURCE,
                name = entry.optString("name").trim().takeIf { it.isNotEmpty() }
            )
        }
        return out.takeIf { it.isNotEmpty() }
    }

    private fun values(attributes: List<Pair<String, String>>, name: String): List<String> =
        attributes.filter { it.first.equals(name, ignoreCase = true) }
            .flatMap { it.second.split(',', ';', '\n', '[', ']') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /**
     * The channel the forecast and the supply view key on. A colour the map knows becomes its letter, which is
     * what inkLevelsJson already uses; anything else keeps the printer's own name, so a photo black or a light
     * cyan is not folded into K or C. "none" (no colour at all) is not a channel name, so the name is used, and
     * only when both are missing does the position name it.
     */
    private fun channel(color: String, name: String, index: Int): String {
        COLOUR_CHANNELS[color.uppercase()]?.let { return it }
        return name.takeIf { it.isNotEmpty() } ?: "marker-${index + 1}"
    }

    private fun kind(raw: String?): SupplyKind = when (raw?.trim()?.lowercase()) {
        "toner" -> SupplyKind.TONER
        "ink" -> SupplyKind.INK
        "drum", "photoconductor" -> SupplyKind.DRUM
        "fuser" -> SupplyKind.FUSER
        "wastetoner", "waste-toner", "waste_toner", "waste" -> SupplyKind.WASTE_TONER
        "maintenance", "maintenancekit", "maintenance-kit", "maintenance_kit" -> SupplyKind.MAINTENANCE_KIT
        else -> SupplyKind.OTHER
    }
}
