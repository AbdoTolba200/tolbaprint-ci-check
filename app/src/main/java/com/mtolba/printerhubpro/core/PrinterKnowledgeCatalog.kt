package com.mtolba.printerhubpro.core

import android.content.Context
import com.mtolba.printerhubpro.model.PrinterDevice
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class PrinterKnowledgeCatalog private constructor(
    private val root: JSONObject
) {

    data class VendorEntry(
        val name: String,
        val aliases: List<String>,
        val families: List<String>,
        val protocolHints: List<String>,
        val knownQuirks: List<String>,
        val recommendedDefaults: Map<String, String>,
        val knownOids: List<String>
    )

    data class ModelEntry(
        val vendor: String,
        val canonicalName: String,
        val aliases: List<String>,
        val family: String,
        val imageHint: String,
        val productUrl: String,
        val driverUrl: String,
        val notes: String,
        val deviceKind: String,
        // Printer Visual Intelligence (spec §3): per-model component hotspots over the
        // product image, relative 0..1 coordinates following the family layout. Only
        // components with a reasonably certain position are listed; anything else must
        // render in the separate component list — never as a guessed dot on the image.
        val hotspots: List<ComponentHotspot> = emptyList(),
        // Spec 46.2: the catalog's per-model image and its provenance. The image is only ever shown through
        // [displayableImage], which refuses an image the file cannot vouch for.
        val deviceId: String? = null,
        val image: String? = null,
        val imageSource: String? = null,
        val imageLicense: String? = null,
        val lastVerified: String? = null,
        val confidence: String = UNVERIFIED_CONFIDENCE
    ) {
        /**
         * The model image the UI may display, or null. 46.2 requires the image, its source, its licence, a verification
         * date and a confidence, so an image missing any of them - or still marked unverified - is not shown at all.
         * A model photo with no provenance reads as fact; showing nothing is the honest answer.
         */
        val displayableImage: String?
            get() {
                if (image.isNullOrBlank()) return null
                if (imageSource.isNullOrBlank()) return null
                if (imageLicense.isNullOrBlank()) return null
                if (lastVerified.isNullOrBlank()) return null
                if (confidence.isBlank()) return null
                if (confidence.equals(UNVERIFIED_CONFIDENCE, ignoreCase = true)) return null
                return image
            }
    }

    /**
     * One interactive marker on the model image. [dataKey] links the marker to live
     * data where it exists: "ink:K|C|M|Y" (reported ink channel), "ink:ALL" (all
     * reported channels), "tray:<index>" (reported tray entry), or "comp:<id>"
     * (informational component without direct telemetry). The UI must show
     * Unknown/Not-Reported when the linked data is absent — never invented values.
     */
    data class ComponentHotspot(
        val id: String,
        val component: String,
        val label: String,
        val dataKey: String,
        val x: Double,
        val y: Double
    )

    fun allVendors(): List<VendorEntry> {
        val arr = root.optJSONArray("vendors") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                add(item.toVendorEntry())
            }
        }
    }

    fun allModels(): List<ModelEntry> {
        val arr = root.optJSONArray("models") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                add(item.toModelEntry())
            }
        }
    }

    fun findByVendor(vendor: String): VendorEntry? {
        val key = vendor.trim().lowercase(Locale.US)
        if (key.isBlank()) return null
        return allVendors().firstOrNull { entry ->
            entry.name.equals(vendor, true) || entry.aliases.any { alias -> key.contains(alias.lowercase(Locale.US)) }
        }
    }

    fun bestMatch(identityText: String): VendorEntry? {
        val key = identityText.lowercase(Locale.US)
        if (key.isBlank()) return null
        return allVendors()
            .map { entry ->
                val score = entry.aliases.count { alias -> key.contains(alias.lowercase(Locale.US)) }
                entry to score
            }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first
    }

    fun bestModelMatch(identityText: String, preferredVendor: String = ""): ModelEntry? {
        val key = identityText.normalizeIdentityKey()
        if (key.isBlank()) return null
        val preferred = preferredVendor.trim().lowercase(Locale.US)
        return allModels()
            .asSequence()
            .filter { preferred.isBlank() || it.vendor.equals(preferredVendor, true) }
            .map { model ->
                val score = model.aliases.maxOfOrNull { alias -> aliasScore(key, alias.normalizeIdentityKey()) } ?: 0
                model to score
            }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<ModelEntry, Int>> { it.second }.thenByDescending { it.first.canonicalName.length })
            .map { it.first }
            .firstOrNull()
    }

    fun bestModelMatch(printer: PrinterDevice): ModelEntry? {
        val identityBlob = listOf(
            printer.catalogModelName,
            printer.modelHint,
            printer.brandHint,
            printer.name,
            printer.customName,
            printer.webTitle,
            printer.webServer,
            printer.vendorProfile,
            printer.deviceKind,
            printer.lastStatusDetails
        ).filter { it.isNotBlank() }.joinToString(" ")
        return bestModelMatch(identityBlob, printer.brandHint)
    }

    /**
     * 46.2: the catalog is keyed by company, model and Device ID. This looks a model up by the Device ID the printer
     * itself reported (IEEE 1284 string). Comparison ignores case, runs of white space and a trailing ';'. Returns the
     * entry only when exactly one model carries that Device ID; none or several gives null, never a guess.
     */
    fun findByDeviceId(reportedDeviceId: String): ModelEntry? {
        val key = reportedDeviceId.normalizeDeviceId()
        if (key.isBlank()) return null
        val hits = allModels().filter { it.deviceId?.normalizeDeviceId() == key }
        return hits.singleOrNull()
    }

    /** 46.2: exact lookup by company + model name + Device ID. All three must match (company and name ignoring case). */
    fun findExact(vendor: String, canonicalName: String, deviceId: String): ModelEntry? {
        val key = deviceId.normalizeDeviceId()
        if (key.isBlank() || vendor.isBlank() || canonicalName.isBlank()) return null
        return allModels().firstOrNull {
            it.vendor.equals(vendor.trim(), true) && it.canonicalName.equals(canonicalName.trim(), true) &&
                it.deviceId?.normalizeDeviceId() == key
        }
    }

    fun troubleshooting(topic: String): List<String> {
        val table = root.optJSONObject("troubleshooting") ?: return emptyList()
        return table.optJSONArray(topic).stringList()
    }

    companion object {
        private const val CATALOG_ASSET_PATH = "catalog/printer_catalog.json"

        fun load(context: Context): PrinterKnowledgeCatalog {
            val json = runCatching {
                context.assets.open(CATALOG_ASSET_PATH).bufferedReader().use { it.readText() }
            }.getOrDefault("{}")
            val root = runCatching { JSONObject(json) }.getOrElse { JSONObject() }
            return PrinterKnowledgeCatalog(root)
        }

        /** Parses a catalog document directly, so what the loader reads can be asserted without an Android asset. */
        fun fromJson(json: String): PrinterKnowledgeCatalog =
            PrinterKnowledgeCatalog(runCatching { JSONObject(json) }.getOrElse { JSONObject() })
    }
}

private fun JSONObject.toVendorEntry(): PrinterKnowledgeCatalog.VendorEntry {
    val defaultsObject = optJSONObject("recommendedDefaults") ?: JSONObject()
    val defaults = defaultsObject.keys().asSequence().associateWith { key -> defaultsObject.optString(key) }
    return PrinterKnowledgeCatalog.VendorEntry(
        name = optString("name", "Generic"),
        aliases = optJSONArray("aliases").stringList(),
        families = optJSONArray("families").stringList(),
        protocolHints = optJSONArray("protocolHints").stringList(),
        knownQuirks = optJSONArray("knownQuirks").stringList(),
        recommendedDefaults = defaults,
        knownOids = optJSONArray("knownOids").stringList()
    )
}

private fun JSONObject.toModelEntry(): PrinterKnowledgeCatalog.ModelEntry {
    return PrinterKnowledgeCatalog.ModelEntry(
        vendor = optString("vendor", "Generic"),
        canonicalName = optString("canonicalName", "Generic Printer"),
        aliases = optJSONArray("aliases").stringList().ifEmpty { listOf(optString("canonicalName", "Generic Printer")) },
        family = optString("family", "generic_network"),
        imageHint = optString("imageHint", "generic"),
        productUrl = optString("productUrl", ""),
        driverUrl = optString("driverUrl", ""),
        notes = optString("notes", ""),
        deviceKind = optString("deviceKind", "NetworkPrinter"),
        hotspots = parseHotspots(optJSONObject("visual")),
        deviceId = nullableString("deviceId"),
        image = nullableString("image"),
        imageSource = nullableString("imageSource"),
        imageLicense = nullableString("imageLicense"),
        lastVerified = nullableString("lastVerified"),
        confidence = optString("confidence", UNVERIFIED_CONFIDENCE).ifBlank { UNVERIFIED_CONFIDENCE }
    )
}

/** A JSON null, an absent key and an empty string all mean "not recorded", never a placeholder value. */
private fun JSONObject.nullableString(key: String): String? {
    if (isNull(key)) return null
    return optString(key, "").trim().ifBlank { null }
}

/** The confidence a model must carry while it has no vouched-for image. Mirrors CatalogSchema.UNVERIFIED. */
internal const val UNVERIFIED_CONFIDENCE = "unverified"

private fun parseHotspots(visual: JSONObject?): List<PrinterKnowledgeCatalog.ComponentHotspot> {
    if (visual == null) return emptyList()
    val arr = visual.optJSONArray("hotspots") ?: return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val x = item.optDouble("x", -1.0)
            val y = item.optDouble("y", -1.0)
            // Ignore malformed entries instead of shipping a guessed dot.
            if (x !in 0.0..1.0 || y !in 0.0..1.0) continue
            add(
                PrinterKnowledgeCatalog.ComponentHotspot(
                    id = item.optString("id", "hotspot-$i"),
                    component = item.optString("component", "component"),
                    label = item.optString("label", "مكون"),
                    dataKey = item.optString("dataKey", "comp:${item.optString("component", "component")}"),
                    x = x,
                    y = y
                )
            )
        }
    }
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

private fun String.normalizeDeviceId(): String =
    trim().trimEnd(';').lowercase(Locale.US).replace(Regex("""\s+"""), " ").trim()

private fun String.normalizeIdentityKey(): String =
    lowercase(Locale.US)
        .replace(Regex("[^a-z0-9]+"), " ")
        .replace(Regex("""\b(series|printer|network|wireless|wifi|all in one|allinone)\b"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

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
