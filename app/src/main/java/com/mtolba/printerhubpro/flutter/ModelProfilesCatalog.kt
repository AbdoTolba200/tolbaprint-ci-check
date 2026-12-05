package com.mtolba.printerhubpro.flutter

import android.content.Context
import com.mtolba.printerhubpro.model.PrinterDevice
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Loader for `assets/printer_models/model_profiles.json` (schema v1, seed
 * 2026-11-04: 11 profiles / 59 components). Tolerant parser: malformed entries
 * are skipped instead of failing the whole catalog. Static per-model knowledge
 * ONLY — component identity, hotspot hints, part numbers, static capacities.
 * Live levels/status NEVER come from here (PVI_DESIGN.md fusion rule).
 */
class ModelProfilesCatalog private constructor(private val profiles: List<Profile>) {

    data class Hotspot(val x: Double, val y: Double)

    data class Component(
        val id: String,
        val type: String,
        val name: String,
        val colorChannel: String,
        val colorHex: String,
        val partNumber: String,
        val hotspot: Hotspot?,
        val dataQuality: String,
        val notes: String,
        val capacitySheets: Int,
        val capacityPages: Int
    )

    data class Profile(
        val id: String,
        val vendor: String,
        val canonicalName: String,
        val aliases: List<String>,
        /** Names that are NOT proven to be this exact model (sibling SKU, unverified, prefix). Match = `alias`. */
        val closestAliases: List<String>,
        val family: String,
        val technology: String,
        val colorCapability: String,
        val layoutQuality: String,
        val dataQuality: String,
        val components: List<Component>
    )

    data class MatchResult(
        val profile: Profile?,
        val matchMethod: String,
        val matchConfidence: Double
    ) {
        /** A part number is read off the screen only when the app matched this exact model. */
        val partNumbersAllowed: Boolean get() = profile != null && matchMethod in EXACT_METHODS

        /** The ONLY way a profile's part number reaches the visual profile. Null unless the match is exact. */
        fun partNumberFor(component: Component): String? =
            component.partNumber.takeIf { partNumbersAllowed && it.isNotBlank() }
    }

    fun allProfiles(): List<Profile> = profiles

    /**
     * Match a printer to a model profile by NAME only. Each name field is matched on its own (never a joined blob),
     * and only fields that carry a model name are used: modelHint, name, customName, webTitle. catalogModelName is an
     * earlier catalog answer and is not evidence. The normalized field must equal the profile's canonical name (with
     * or without the vendor) or one of its aliases, and the union of hits over all fields must be ONE profile;
     * ambiguity gives no profile. There is no fallback to "same vendor and technology": that is not an identity.
     *
     * Methods:
     *  - `exact`   a field equals the canonical model name or one of `aliases` (other spellings of THIS model).
     *  - `catalog` the knowledge catalog resolved one exact entry whose canonical name is this profile's.
     *  - `alias`   a field equals one of `closestAliases` only. That is the CLOSEST profile, not proof of the
     *              printer's own model. No part numbers.
     *  - `none`    no profile (matched=false): generic layout, list-only components.
     *
     * RULE for editing model_profiles.json (read this before adding an alias): a part number is a claim about a
     * physical object a person will buy. `aliases` is ONLY for another spelling or shorthand of the SAME model
     * ("M404dn", "OJP 9020", "iR2425"). A different SKU (M404dw), an unverified model (G3411), or a prefix that could
     * be several models (MS421) goes in `closestAliases`. A model whose consumable differs (ET-2810 uses bottle
     * 104/522, L3250 uses 103) is in neither: leave it out, or give it its own verified profile. When unsure, use
     * `closestAliases`. Do not show a part number from a retailer page.
     */
    fun match(
        printer: PrinterDevice,
        knowledgeCatalog: com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog?
    ): MatchResult {
        val keys = listOf(printer.modelHint, printer.name, printer.customName, printer.webTitle)
            .map { it.identityKey() }
            .filter { it.isNotBlank() }
            .distinct()
        val hits = keys.map { key -> profiles.filter { it.matchKinds(key).isNotEmpty() } to key }
            .filter { it.first.isNotEmpty() }
        if (hits.isNotEmpty() && hits.none { it.first.size != 1 }) {
            val profile = hits.map { it.first.single() }.distinctBy { it.id }.singleOrNull()
            if (profile != null) {
                val exact = hits.any { (_, key) -> EXACT_NAME in profile.matchKinds(key) }
                return if (exact) MatchResult(profile, "exact", 0.96) else MatchResult(profile, "alias", 0.9)
            }
        }
        val canonical = knowledgeCatalog?.bestModelMatch(printer)?.canonicalName.orEmpty().identityKey()
        if (canonical.isNotBlank()) {
            val viaCatalog = profiles.filter { it.canonicalName.identityKey() == canonical }
            if (viaCatalog.size == 1) return MatchResult(viaCatalog.single(), "catalog", 0.96)
        }
        return MatchResult(profile = null, matchMethod = "none", matchConfidence = 0.0)
    }

    private fun Profile.matchKinds(key: String): Set<String> = buildSet {
        val canonical = canonicalName.identityKey()
        val noVendor = canonical.removePrefix(vendor.identityKey()).trim()
        if (key == canonical || (noVendor.isNotBlank() && key == noVendor)) add(EXACT_NAME)
        if (aliases.any { it.identityKey() == key }) add(EXACT_NAME)
        if (closestAliases.any { it.identityKey() == key }) add(ALIAS_NAME)
    }

    companion object {
        private const val PROFILES_ASSET_PATH = "printer_models/model_profiles.json"
        private const val EXACT_NAME = "exact"
        private const val ALIAS_NAME = "alias"
        val EXACT_METHODS: Set<String> = setOf("exact", "catalog")

        private fun String.identityKey(): String =
            lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), " ")
                .replace(Regex("""\b(series|printer|network|wireless|wifi|all in one|allinone)\b"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()

        fun load(context: Context): ModelProfilesCatalog {
            val json = runCatching {
                context.assets.open(PROFILES_ASSET_PATH).bufferedReader().use { it.readText() }
            }.getOrDefault("{}")
            return fromJson(json)
        }

        fun fromJson(json: String): ModelProfilesCatalog {
            val root = runCatching { JSONObject(json) }.getOrElse { JSONObject() }
            val arr = root.optJSONArray("profiles") ?: JSONArray()
            val profiles = buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val profile = parseProfile(item) ?: continue
                    add(profile)
                }
            }
            return ModelProfilesCatalog(profiles)
        }

        private fun parseProfile(item: JSONObject): Profile? {
            val id = item.optString("id").trim()
            if (id.isBlank()) return null
            val components = buildList {
                val compArr = item.optJSONArray("components") ?: JSONArray()
                for (i in 0 until compArr.length()) {
                    val compItem = compArr.optJSONObject(i) ?: continue
                    val component = parseComponent(compItem) ?: continue
                    add(component)
                }
            }
            return Profile(
                id = id,
                vendor = item.optString("vendor", "Generic"),
                canonicalName = item.optString("canonicalName", id),
                aliases = item.optJSONArray("aliases").stringList().ifEmpty { listOf(item.optString("canonicalName", id)) },
                closestAliases = item.optJSONArray("closestAliases").stringList(),
                family = item.optString("family", ""),
                technology = item.optString("technology", ""),
                colorCapability = item.optString("colorCapability", ""),
                layoutQuality = item.optString("layoutQuality", "none"),
                dataQuality = item.optString("dataQuality", "generic"),
                components = components
            )
        }

        private fun parseComponent(item: JSONObject): Component? {
            val id = item.optString("id").trim()
            val type = item.optString("type").trim()
            if (id.isBlank() || type.isBlank()) return null
            val hotspotObj = item.optJSONObject("hotspot")
            val hotspot = hotspotObj?.let { obj ->
                val x = obj.optDouble("x", -1.0)
                val y = obj.optDouble("y", -1.0)
                // Malformed/out-of-range hotspots are dropped: no guessed dots (PVI §6).
                if (x in 0.0..1.0 && y in 0.0..1.0) Hotspot(x, y) else null
            }
            return Component(
                id = id,
                type = type,
                name = item.optString("name", id),
                colorChannel = item.optString("colorChannel", "none"),
                colorHex = item.optString("colorHex", ""),
                partNumber = item.optString("partNumber", ""),
                hotspot = hotspot,
                dataQuality = item.optString("dataQuality", "generic"),
                notes = item.optString("notes", ""),
                capacitySheets = item.optInt("capacitySheets", -1),
                capacityPages = item.optInt("capacityPages", -1)
            )
        }

        private fun JSONArray?.stringList(): List<String> {
            if (this == null) return emptyList()
            return buildList {
                for (i in 0 until length()) {
                    val value = optString(i).trim()
                    if (value.isNotBlank()) add(value)
                }
            }
        }

    }
}
