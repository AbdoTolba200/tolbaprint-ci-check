package com.mtolba.printerhubpro.core.catalog

import org.json.JSONObject

/**
 * One model profile (schema 1). Every value here comes from the catalog, never from the printer. The capabilities
 * are HINTS: the live probe decides what the printer can do. images, hotspots, errorCodes and quirks are kept as
 * raw JSON for the workstreams that fill them; this patch does not interpret them.
 */
data class CatalogProfile(
    val id: String,
    val make: String,
    val model: String,
    val ieee1284Mdl: String?,
    val technology: String?,
    val colour: Boolean?,
    val duplex: Boolean?,
    val paperSizes: List<String>,
    val trays: List<String>,
    val mediaTypes: List<String>,
    val resolutionsDpi: List<String>,
    val ppm: String?,
    val drivers: List<String>,
    val sourceName: String,
    val sourceRecord: String,
    val licenceNote: String,
    val specificity: String,
    val verifiedOnDevice: Boolean,
    val profileRev: Int,
    val imagesJson: String,
    val hotspotsJson: String,
    val errorCodesJson: String,
    val quirksJson: String
) {
    companion object {
        const val SCHEMA = 1
        const val SPECIFICITY_GENERIC = "generic_from_catalog"
        const val SPECIFICITY_DEVICE_VERIFIED = "device_verified"

        /** The profile with [id] from one shard's text, or null (bad JSON, other schema, id absent). Never throws. */
        fun fromShard(shardText: String, id: String): CatalogProfile? = runCatching {
            val shard = JSONObject(shardText)
            if (shard.optInt("schema", -1) != SCHEMA) return null
            val p = shard.getJSONObject("profiles").optJSONObject(id) ?: return null
            if (p.optInt("schema", -1) != SCHEMA || p.optString("id") != id) return null
            val ident = p.getJSONObject("identity")
            val cap = p.optJSONObject("capabilities_hint") ?: JSONObject()
            val src = p.optJSONObject("source") ?: JSONObject()
            CatalogProfile(
                id = id,
                make = ident.optString("make"),
                model = ident.optString("model"),
                ieee1284Mdl = ident.nullable("ieee1284_mdl"),
                technology = cap.nullable("technology"),
                colour = cap.nullableBool("colour"),
                duplex = cap.nullableBool("duplex"),
                paperSizes = cap.strings("paper_sizes"),
                trays = cap.strings("trays"),
                mediaTypes = cap.strings("media_types"),
                resolutionsDpi = cap.strings("resolutions_dpi"),
                ppm = cap.nullable("ppm"),
                drivers = cap.strings("drivers"),
                sourceName = src.optString("name"),
                sourceRecord = src.optString("record"),
                licenceNote = src.optString("licence_note"),
                specificity = p.optString("specificity", SPECIFICITY_GENERIC),
                verifiedOnDevice = p.optBoolean("verified_on_device", false),
                profileRev = p.optInt("profile_rev", 0),
                imagesJson = (p.optJSONArray("images") ?: org.json.JSONArray()).toString(),
                hotspotsJson = (p.optJSONArray("hotspots") ?: org.json.JSONArray()).toString(),
                errorCodesJson = (p.optJSONArray("error_codes") ?: org.json.JSONArray()).toString(),
                quirksJson = (p.optJSONArray("quirks") ?: org.json.JSONArray()).toString()
            )
        }.getOrNull()

        private fun JSONObject.nullable(k: String): String? =
            if (isNull(k)) null else optString(k, "").trim().ifBlank { null }

        private fun JSONObject.nullableBool(k: String): Boolean? =
            if (isNull(k) || !has(k)) null else optBoolean(k)

        private fun JSONObject.strings(k: String): List<String> {
            val a = optJSONArray(k) ?: return emptyList()
            return List(a.length()) { a.optString(it).trim() }.filter { it.isNotBlank() }
        }
    }
}
