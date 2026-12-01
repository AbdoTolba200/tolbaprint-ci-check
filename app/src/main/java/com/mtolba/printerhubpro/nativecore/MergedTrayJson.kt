package com.mtolba.printerhubpro.nativecore

import org.json.JSONArray
import org.json.JSONObject

/** Output bin from the Rust merged status (SNMP prtOutputTable). Never FULL without a reported zero. */
data class MergedOutputTray(
    val name: String,
    /** READY, NEAR_FULL, FULL, UNKNOWN or NOT_REPORTED. */
    val state: String,
    /** Free space percent; -1 when not reported. */
    val freePercent: Int,
    val sourceProtocol: String
)

/** Parses `outputTrays` from the merged status JSON; absent or malformed entries are skipped. */
internal fun parseMergedOutputTrays(arr: JSONArray?): List<MergedOutputTray> {
    if (arr == null) return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val item: JSONObject = arr.optJSONObject(i) ?: continue
            add(
                MergedOutputTray(
                    name = item.optString("name").trim().ifBlank { "Output" },
                    state = item.optString("state", "NOT_REPORTED").uppercase(),
                    freePercent = item.optInt("freePercent", -1),
                    sourceProtocol = item.optString("sourceProtocol")
                )
            )
        }
    }
}
