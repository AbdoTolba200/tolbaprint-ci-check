package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Serialises what the knowledge catalog knows about printer models into the profile database
 * document the native engine loads (spec 6.3, `capabilities/profile_db.rs`).
 *
 * Structure only, and deliberately so. An entry says "this make and model family exists"; its
 * attribute list is always empty. Nothing in the catalog vouches for a capability the engine
 * reads: `recommendedDefaults` are the values the UI should preselect, and turning "recommended
 * default: one-sided" into "this model supports duplex" would invent a capability claim out of a
 * preference. `protocolHints` and `knownOids` describe how to talk to a device and where to read
 * it, and neither is one of the engine's `attribute::` constants. So there is no honest mapping
 * yet, and the serializer emits none rather than a plausible one.
 *
 * An empty or unreadable catalog serialises to `{"profiles":[]}`: an empty database claims
 * nothing, which is the correct answer when nothing verified is known. A profile is never
 * fabricated to fill the gap.
 */
object PrinterProfileDatabaseJson {

    /** Root key the native loader reads; a bare array is also accepted there. */
    const val ROOT_KEY = "profiles"

    /** The profile document for a catalog. Entries carry a make, a model family, and no claims. */
    fun fromCatalog(catalog: PrinterKnowledgeCatalog): String =
        profilesJson(catalog.allModels().map { model -> model.vendor to model.family })

    /**
     * The profile document for a list of make/model-family pairs.
     *
     * A pair with a blank side is skipped: the native matcher requires both to be non-empty, and
     * emitting a blank one would only produce an entry that can never match. Duplicates are
     * collapsed case-insensitively, because the native lookup compares case-insensitively and two
     * entries differing only in case would be one entry that silently shadows the other.
     */
    fun profilesJson(models: List<Pair<String, String>>): String {
        val seen = LinkedHashSet<String>()
        val profiles = JSONArray()
        for ((vendor, family) in models) {
            val make = vendor.trim()
            val modelFamily = family.trim()
            if (make.isEmpty() || modelFamily.isEmpty()) continue
            val key = make.lowercase(Locale.US) + "\u0000" + modelFamily.lowercase(Locale.US)
            if (!seen.add(key)) continue
            profiles.put(
                JSONObject()
                    .put("make", make)
                    .put("modelFamily", modelFamily)
                    .put("attributes", JSONArray())
            )
        }
        return JSONObject().put(ROOT_KEY, profiles).toString()
    }

    /** The document for a catalog that was not loaded or held nothing: an empty profile set. */
    fun empty(): String = JSONObject().put(ROOT_KEY, JSONArray()).toString()
}
