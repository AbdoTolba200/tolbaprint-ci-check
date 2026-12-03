package com.mtolba.printerhubpro.core

import org.json.JSONArray

/**
 * §6.13: one tray as the capability query reported it.
 *
 * [kind] is the app's reading of the device's own word ("tray-1", "manual", "multipurpose",
 * "envelope", "roll", "output", "unknown"); [name] is the device's word itself, untouched.
 * [paperState] is "available" or "empty" only when the device said so, and "unknown" when it
 * said nothing - a silent tray is never shown as empty.
 */
data class CapabilityTray(
    val id: String,
    val name: String,
    val kind: String = "unknown",
    val source: String = "",
    val paperState: String = "unknown",
    val capacity: Int? = null,
    val currentLevel: Int? = null
) {
    /** §6.13: true only when the device actually reported how much paper is in the tray. */
    val hasLevel: Boolean get() = currentLevel != null
}

/**
 * §6.13: reads the tray arrays out of the capability query's JSON.
 *
 * Pure and null-safe on purpose: the bridge JSON is a boundary, and a tray list that fails to
 * parse must be empty rather than wrong. Both spellings of the paper state are accepted because
 * the Rust struct keeps snake_case while the capability envelope is camelCase.
 */
object CapabilityTrayParser {

    fun inputTrays(json: org.json.JSONObject?): List<CapabilityTray> = trays(json, "inputTrays")

    fun outputTrays(json: org.json.JSONObject?): List<CapabilityTray> =
        trays(json, "outputTrays").map { it.copy(kind = if (it.kind == "unknown") "output" else it.kind) }

    private fun trays(json: org.json.JSONObject?, key: String): List<CapabilityTray> {
        val array: JSONArray = json?.optJSONArray(key) ?: return emptyList()
        val out = ArrayList<CapabilityTray>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val name = item.optString("name").trim()
            val id = item.optString("id").trim()
            if (id.isBlank() && name.isBlank()) continue
            out += CapabilityTray(
                id = id.ifBlank { "tray-" + (index + 1) },
                name = name,
                kind = item.optString("kind").trim().ifBlank { "unknown" },
                source = item.optString("source").trim(),
                paperState = firstNonBlank(item, "paperState", "paper_state", "unknown"),
                capacity = positiveOrNull(item, "capacity"),
                currentLevel = nonNegativeOrNull(item, "currentLevel", "current_level")
            )
        }
        return out
    }

    private fun firstNonBlank(item: org.json.JSONObject, vararg keys: String): String {
        val fallback = keys.last()
        for (key in keys.dropLast(1)) {
            val value = item.optString(key).trim()
            if (value.isNotBlank()) return value
        }
        return fallback
    }

    private fun positiveOrNull(item: org.json.JSONObject, key: String): Int? =
        item.optInt(key, 0).takeIf { it > 0 }

    private fun nonNegativeOrNull(item: org.json.JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (item.has(key) && !item.isNull(key)) {
                val value = item.optInt(key, -1)
                if (value >= 0) return value
            }
        }
        return null
    }
}
