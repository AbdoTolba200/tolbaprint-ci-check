package com.mtolba.printerhubpro.printing

import org.json.JSONArray
import org.json.JSONObject

/**
 * Spec 7.3: the adjustments the app made to a job's stored defaults, as the text kept on the job row.
 * "[]" means the job was built with no change; null (no text) means nothing was recorded.
 */
object PresetAdjustmentsCodec {

    fun toJson(adjustments: List<PresetAdjustment>): String = JSONArray().also { arr ->
        adjustments.forEach {
            arr.put(JSONObject().put("field", it.field).put("from", it.from).put("to", it.to).put("reason", it.reason))
        }
    }.toString()

    /** null when nothing was recorded or the text is not a valid record: never a guessed empty list. */
    fun fromJson(text: String?): List<PresetAdjustment>? {
        if (text.isNullOrBlank()) return null
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return null
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: return null
                add(PresetAdjustment(o.optString("field"), o.optString("from"), o.optString("to"), o.optString("reason")))
            }
        }
    }
}
