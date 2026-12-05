package com.mtolba.printerhubpro.data

import org.json.JSONObject
import java.util.Locale

/**
 * Spec 46.2 (verbatim from the user's document):
 *   قاعدة بيانات مُصدَّرة بنسخة (versioned JSON) مفتاحها الشركة والموديل وDevice ID، وتحتوي لكل موديل:
 *   الصورة، ومصدرها، وترخيصها، وتاريخ آخر تحقق، ودرجة الثقة، وخريطة مواضع الخراطيش والأدراج.
 *
 * The catalog asset (assets/catalog/printer_catalog.json) is that versioned JSON database. This file holds its schema:
 * the version it accepts, the identity key, the per-model fields the sentence names, and the validation that refuses a
 * catalog claiming more than it records.
 *
 * Two refusals matter and both are deliberate:
 * - an unknown schema version is refused rather than read with guessed fields, because a newer file may mean something
 *   different by a key this code already knows;
 * - an image without a source, a licence and a verification date is refused, and a model with no image must say
 *   "unverified". Absence is a true statement; an unsourced image is not.
 */
object CatalogSchema {

    const val CURRENT_VERSION = 1

    /** Versions this code knows how to read. A file outside this set is refused, not guessed at. */
    val supportedVersions: Set<Int> = setOf(CURRENT_VERSION)

    /** The per-model keys 46.2 names, in the order the sentence lists them. */
    val requiredModelKeys: List<String> = listOf(
        "vendor",
        "canonicalName",
        "deviceId",
        "image",
        "imageSource",
        "imageLicense",
        "lastVerified",
        "confidence",
        "visual"
    )

    /** The confidence a model must carry when it has no image. */
    const val UNVERIFIED = "unverified"

    data class Result(val ok: Boolean, val problems: List<String>) {
        /** True when [modelName] is named in a problem, which is how a caller finds the row that failed. */
        fun mentions(modelName: String): Boolean = problems.any { it.contains(modelName) }
    }

    /** One cartridge or tray position on the model image, in 0..1 coordinates relative to that image. */
    data class Position(
        val component: String,
        val label: String,
        val dataKey: String,
        val x: Double,
        val y: Double
    )

    /**
     * Validates a whole catalog file against 46.2. An empty problem list means the file says what the sentence requires.
     */
    fun validate(root: JSONObject): Result {
        val problems = mutableListOf<String>()

        val version = if (root.has("schemaVersion")) root.optInt("schemaVersion", -1) else -1
        if (version !in supportedVersions) {
            problems += "schemaVersion: $version is not one of $supportedVersions"
        }

        val models = root.optJSONArray("models")
        if (models == null) {
            problems += "models: the catalog has no models array"
            return Result(false, problems)
        }
        if (models.length() == 0) {
            problems += "models: the catalog is empty"
        }

        val seenKeys = mutableSetOf<String>()
        for (i in 0 until models.length()) {
            val model = models.optJSONObject(i)
            if (model == null) {
                problems += "models[$i]: not an object"
                continue
            }
            val name = model.optString("canonicalName", "models[$i]")
            problems += validateModel(model, name)

            val key = identityKey(
                vendor = model.optString("vendor", ""),
                model = model.optString("canonicalName", ""),
                deviceId = if (model.isNull("deviceId")) null else model.optString("deviceId", "")
            )
            if (!seenKeys.add(key)) {
                problems += "$name: duplicate identity key $key, the catalog is keyed by vendor, model and Device ID"
            }
        }
        return Result(problems.isEmpty(), problems)
    }

    private fun validateModel(model: JSONObject, name: String): List<String> {
        val problems = mutableListOf<String>()
        for (key in requiredModelKeys) {
            if (!model.has(key)) {
                problems += "$name: missing $key"
            }
        }

        // The image and its provenance move together: an image that cannot be sourced is not evidence.
        val hasImage = !model.isNull("image")
        if (hasImage) {
            for (key in listOf("imageSource", "imageLicense", "lastVerified")) {
                if (model.isNull(key) || model.optString(key, "").isBlank()) {
                    problems += "$name: image present without $key"
                }
            }
            if (model.optString("confidence", UNVERIFIED) == UNVERIFIED) {
                problems += "$name: image present but confidence is still $UNVERIFIED"
            }
        } else {
            // No image is honest; calling it anything but unverified is not.
            val confidence = model.optString("confidence", "")
            if (confidence != UNVERIFIED) {
                problems += "$name: no image, so confidence must be $UNVERIFIED, found '$confidence'"
            }
        }

        problems += validatePositions(model, name)
        return problems
    }

    private fun validatePositions(model: JSONObject, name: String): List<String> {
        val problems = mutableListOf<String>()
        val visual = model.optJSONObject("visual") ?: return emptyList()
        val hotspots = visual.optJSONArray("hotspots") ?: return emptyList()
        for (i in 0 until hotspots.length()) {
            val spot = hotspots.optJSONObject(i)
            if (spot == null) {
                problems += "$name: position $i is not an object"
                continue
            }
            val component = spot.optString("component", "").trim()
            if (component.isEmpty()) {
                problems += "$name: position $i has no component"
            }
            val x = spot.optDouble("x", -1.0)
            val y = spot.optDouble("y", -1.0)
            if (x !in 0.0..1.0 || y !in 0.0..1.0) {
                problems += "$name: position '${component.ifEmpty { "#$i" }}' is outside the image ($x, $y)"
            }
        }
        return problems
    }

    /**
     * 46.2's key: vendor, model and Device ID, folded so the same printer written two ways is one key. A model with no
     * Device ID is keyed by vendor and model alone, with an empty third segment rather than a guessed one.
     */
    fun identityKey(vendor: String, model: String, deviceId: String?): String =
        listOf(vendor, model, deviceId.orEmpty())
            .map { it.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ") }
            .joinToString("|")

    /**
     * Finds a model by the 46.2 key. An entry recorded against a specific Device ID wins over the model-wide entry; when
     * the Device ID is unknown or unmatched, the model-wide entry is the answer, and when neither exists the result is
     * null rather than a near match.
     */
    fun findModel(root: JSONObject, vendor: String, model: String, deviceId: String?): JSONObject? {
        val models = root.optJSONArray("models") ?: return null
        val wanted = identityKey(vendor, model, deviceId)
        val modelWide = identityKey(vendor, model, null)
        var fallback: JSONObject? = null
        for (i in 0 until models.length()) {
            val candidate = models.optJSONObject(i) ?: continue
            val key = identityKey(
                vendor = candidate.optString("vendor", ""),
                model = candidate.optString("canonicalName", ""),
                deviceId = if (candidate.isNull("deviceId")) null else candidate.optString("deviceId", "")
            )
            if (key == wanted) return candidate
            if (key == modelWide) fallback = candidate
        }
        return fallback
    }

    /**
     * The cartridge and tray position map for one model, keyed by component id. A model with no map returns an empty map,
     * which means "not recorded", not "no cartridges"; entries outside the image are dropped rather than drawn as a
     * guessed dot.
     */
    fun positionsOf(model: JSONObject): Map<String, Position> {
        val visual = model.optJSONObject("visual") ?: return emptyMap()
        val hotspots = visual.optJSONArray("hotspots") ?: return emptyMap()
        val positions = linkedMapOf<String, Position>()
        for (i in 0 until hotspots.length()) {
            val spot = hotspots.optJSONObject(i) ?: continue
            val component = spot.optString("component", "").trim()
            if (component.isEmpty()) continue
            val x = spot.optDouble("x", -1.0)
            val y = spot.optDouble("y", -1.0)
            if (x !in 0.0..1.0 || y !in 0.0..1.0) continue
            positions[component] = Position(
                component = component,
                label = spot.optString("label", component),
                dataKey = spot.optString("dataKey", "comp:$component"),
                x = x,
                y = y
            )
        }
        return positions
    }
}
