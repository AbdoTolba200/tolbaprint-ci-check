package com.mtolba.printerhubpro.core.catalog

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds a tiny catalog in memory with the same layout as the published zip. */
internal object CatalogTestSupport {
    fun profile(
        make: String, model: String, mdl: String? = null, colour: Boolean? = true, duplex: Boolean? = true,
        trays: List<String> = listOf("Tray1", "Tray2"), specificity: String = "generic_from_catalog", verified: Boolean = false
    ): Pair<String, JSONObject> {
        val id = CatalogKey.slug("$make $model")
        return id to JSONObject()
            .put("schema", 1).put("id", id).put("profile_rev", 1)
            .put("identity", JSONObject().put("make", make).put("model", model).put("aliases", JSONArray())
                .put("ieee1284_mdl", mdl ?: JSONObject.NULL).put("command_set", JSONObject.NULL))
            .put("capabilities_hint", JSONObject().put("technology", "laser")
                .put("colour", colour ?: JSONObject.NULL).put("duplex", duplex ?: JSONObject.NULL)
                .put("paper_sizes", JSONArray(listOf("A4", "Letter"))).put("trays", JSONArray(trays))
                .put("media_types", JSONArray()).put("resolutions_dpi", JSONArray()).put("ppm", "30").put("drivers", JSONArray(listOf("drv"))))
            .put("source", JSONObject().put("name", "OpenPrinting foomatic-db").put("record", "printer/x.xml")
                .put("ppd", JSONObject.NULL).put("licence_note", "facts only; PPD files not redistributed"))
            .put("images", JSONArray()).put("hotspots", JSONArray()).put("error_codes", JSONArray()).put("quirks", JSONArray())
            .put("specificity", specificity).put("verified_on_device", verified)
    }

    /** files: path relative to catalog/ -> bytes. Returns (zip, manifest text). */
    fun archive(files: Map<String, ByteArray>, extraEntries: Map<String, ByteArray> = emptyMap(), tamper: Boolean = false): Pair<ByteArray, String> {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((p, b) in files + extraEntries) {
                z.putNextEntry(ZipEntry("catalog/$p")); z.write(if (tamper && p == "index.json") b + 1 else b); z.closeEntry()
            }
        }
        val zip = bos.toByteArray()
        val lines = files.entries.sortedBy { it.key }.map { CatalogArchive.sha256(it.value) + "  " + it.key } +
            (CatalogArchive.sha256(zip) + "  " + CatalogArchive.ZIP_NAME)
        return zip to lines.joinToString("\n") + "\n"
    }

    /** Index with the given (make, model, mdl) entries. */
    fun indexJson(vararg e: Triple<String, String, String>): String {
        val makes = e.map { it.first }.distinct().sorted()
        val lines = e.joinToString("\n") { "${makes.indexOf(it.first)}\t${it.second}\t${it.third}" }
        return JSONObject().put("v", 1).put("makes", JSONArray(makes)).put("entries", lines).toString()
    }

    fun shardJson(make: String, vararg profiles: Pair<String, JSONObject>): String {
        val o = JSONObject()
        profiles.forEach { o.put(it.first, it.second) }
        return JSONObject().put("schema", 1).put("make", make).put("count", profiles.size).put("profiles", o).toString()
    }

    /** A complete catalog: HP LaserJet Pro M404 (mdl given), Epson XP-4100 Series, and two Ricoh entries sharing a model. */
    fun sampleFiles(): Map<String, ByteArray> {
        val hp = profile("HP", "LaserJet Pro M404", mdl = "HP LaserJet Pro M404n")
        val ep = profile("Epson", "XP-4100 Series", colour = true, duplex = true, trays = listOf("Upper"))
        val r1 = profile("Ricoh", "Twin 100"); val r2 = profile("Ricoh", "Twin-100 Series")
        return mapOf(
            "index.json" to indexJson(
                Triple("HP", "LaserJet Pro M404", "HP LaserJet Pro M404n"), Triple("Epson", "XP-4100 Series", ""),
                Triple("Ricoh", "Twin 100", ""), Triple("Ricoh", "Twin-100 Series", "")
            ).toByteArray(),
            "shards/hp.json" to shardJson("HP", hp).toByteArray(),
            "shards/epson.json" to shardJson("Epson", ep).toByteArray(),
            "shards/ricoh.json" to shardJson("Ricoh", r1, r2).toByteArray(),
            "README.md" to "x".toByteArray()
        )
    }
}
