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
    )

    fun allProfiles(): List<Profile> = profiles

    /**
     * Match a printer to a model profile. Method resolution (contract §3):
     *  - `alias`   — raw identity blob (names/hints/web title) directly matches a profile alias.
     *  - `catalog` — the knowledge catalog already resolved an exact model whose canonical
     *                name matches the profile (identity confirmed through printer_catalog.json).
     *  - `family`  — only vendor + technology agree (weakest, low confidence).
     * Returns matched=false (profile=null) when nothing above generic disagreement —
     * never a near-model match.
     */
    fun match(
        printer: PrinterDevice,
        knowledgeCatalog: com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog?
    ): MatchResult {
        val identity = listOf(
            printer.catalogModelName,
            printer.modelHint,
            printer.brandHint,
            printer.name,
            printer.customName,
            printer.webTitle,
            printer.vendorProfile,
            printer.deviceKind
        ).filter { it.isNotBlank() }.joinToString(" ").lowercase(Locale.US)
        if (identity.isNotBlank()) {
            var best: Pair<Profile, Int>? = null
            for (profile in profiles) {
                val score = profile.aliases.maxOfOrNull { alias ->
                    aliasScore(identity, alias.lowercase(Locale.US))
                } ?: 0
                if (score > 0 && (best == null || score > best.second)) {
                    best = profile to score
                }
            }
            best?.let { (profile, score) ->
                // Require a real identity hit (alias token or substring), not noise.
                if (score >= 55) {
                    return MatchResult(profile, "alias", 0.9)
                }
            }
        }
        val canonical = knowledgeCatalog?.bestModelMatch(printer)?.canonicalName
            .orEmpty()
            .trim()
            .lowercase(Locale.US)
        if (canonical.isNotBlank()) {
            val viaCatalog = profiles.firstOrNull { profile ->
                profile.canonicalName.lowercase(Locale.US) == canonical ||
                    profile.aliases.any { alias -> canonical == alias.lowercase(Locale.US) || canonical.contains(alias.lowercase(Locale.US)) }
            }
            if (viaCatalog != null) {
                return MatchResult(viaCatalog, "catalog", 0.96)
            }
        }
        // Family fallback: same vendor + same technology class only.
        val vendor = printer.vendorProfile.ifBlank { printer.brandHint }.trim().lowercase(Locale.US)
        val text = (identity + " " + printer.deviceKind.lowercase(Locale.US))
        if (vendor.isNotBlank()) {
            val familyCandidate = profiles.firstOrNull { profile ->
                profile.vendor.lowercase(Locale.US) == vendor &&
                    technologyMatches(profile.technology, text)
            }
            if (familyCandidate != null) {
                return MatchResult(familyCandidate, "family", 0.6)
            }
        }
        return MatchResult(profile = null, matchMethod = "family", matchConfidence = 0.0)
    }

    private fun technologyMatches(technology: String, identityText: String): Boolean {
        val tech = technology.lowercase(Locale.US)
        return when {
            tech.contains("inktank") -> identityText.contains("tank") || identityText.contains("ecotank") || identityText.contains("g")
            tech == "laser" -> identityText.contains("laser")
            tech.contains("inkjet") -> identityText.contains("ink") || identityText.contains("jet") || identityText.contains("pixma")
            else -> false
        }
    }

    companion object {
        private const val PROFILES_ASSET_PATH = "printer_models/model_profiles.json"

        fun load(context: Context): ModelProfilesCatalog {
            val json = runCatching {
                context.assets.open(PROFILES_ASSET_PATH).bufferedReader().use { it.readText() }
            }.getOrDefault("{}")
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

        private fun aliasScore(identity: String, alias: String): Int {
            if (identity.isBlank() || alias.isBlank()) return 0
            if (identity == alias) return 100
            val aliasTokens = alias.split(' ').filter { it.isNotBlank() }
            val identityTokens = identity.split(' ').filter { it.isNotBlank() }.toSet()
            var score = 0
            aliasTokens.forEach { token ->
                if (identityTokens.contains(token)) score += 14
            }
            if (identity.contains(alias)) score += 55
            if (alias.contains(identity)) score += 20
            return score
        }
    }
}
