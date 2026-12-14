package com.mtolba.printerhubpro.printing

import org.json.JSONArray
import org.json.JSONObject

/**
 * Spec 34.26: the margins one printer advertised, per edge, in hundredths of a millimetre.
 *
 * PWG 5100.7 defines media-{top,bottom,left,right}-margin-supported as a 1setOf integer: the device
 * lists the margins it can print to, not one floor. The app used to keep only the smallest of them and
 * then accept any value at or above it, which sent numbers the device never advertised - 8.5 mm to a
 * printer that only ever offered 4.23 or 8.47. The set is kept as reported, in reported order, and the
 * only value a single control may offer is one every edge advertises.
 *
 * The unit is fixed by the attribute definition (IPP integer margins are hundredths of a millimetre),
 * and it is stored beside the values as [UNIT] so that a later change which stores something else has
 * to change a key the engine then refuses. Nothing here converts to millimetres except [mmText] and
 * [hundredthsOf], which exist for the one control and for the sentence under it.
 */
data class MarginValues(
    val top: List<Int>,
    val bottom: List<Int>,
    val left: List<Int>,
    val right: List<Int>
) {
    /** The values advertised on this edge, ascending and de-duplicated. Empty means it stated none. */
    fun offered(edge: String): List<Int> = when (edge) {
        EDGE_TOP -> top
        EDGE_BOTTOM -> bottom
        EDGE_LEFT -> left
        EDGE_RIGHT -> right
        else -> emptyList()
    }.distinct().sorted()

    /**
     * The values advertised on every edge, ascending: the only numbers a single control that fills all
     * four edges can honestly offer. Empty means the four edges share no value, so there is nothing to
     * offer and no margin can be sent - which is a fact about the printer, not a failure.
     */
    val offeredEverywhere: List<Int>
        get() {
            val everywhere = top.distinct().filter { value ->
                value in bottom && value in left && value in right
            }
            return everywhere.sorted()
        }

    /** The smallest margin every edge advertises: the control's default, and the printer's own floor. */
    val defaultHundredths: Int?
        get() = offeredEverywhere.firstOrNull()

    /** True only when every edge advertises this value, which is what sending one value on all four means. */
    fun carries(hundredths: Int): Boolean = hundredths in offeredEverywhere

    /**
     * The nearest value the printer advertises on every edge, for a request that named one it does not.
     * A tie goes to the larger: when the app has to move a person's margin, it moves it to the side that
     * keeps the content inside the page rather than to the side that runs it off the edge.
     */
    fun nearestOffered(hundredths: Int): Int? {
        val offered = offeredEverywhere
        if (offered.isEmpty()) return null
        val below = offered.filter { it <= hundredths }.maxOrNull()
        val above = offered.firstOrNull { it >= hundredths }
        return when {
            below == null -> above
            above == null -> below
            hundredths - below < above - hundredths -> below
            else -> above
        }
    }

    /** True when every edge stated at least one value; a partial answer is not a margin setting. */
    val statedOnEveryEdge: Boolean
        get() = top.isNotEmpty() && bottom.isNotEmpty() && left.isNotEmpty() && right.isNotEmpty()

    /** The smallest margin each edge advertises, as the row's minima: null when an edge stated none. */
    fun minima(): Map<String, Int?> = mapOf(
        EDGE_TOP to offered(EDGE_TOP).firstOrNull(),
        EDGE_BOTTOM to offered(EDGE_BOTTOM).firstOrNull(),
        EDGE_LEFT to offered(EDGE_LEFT).firstOrNull(),
        EDGE_RIGHT to offered(EDGE_RIGHT).firstOrNull()
    )

    /**
     * The margins row the engine's own rule reads (capabilities::models::JobSettingSupport), in the
     * exact camelCase shape the capability reply uses. The app builds it from the sets it stored so the
     * engine validates the numbers the app is about to send, not a second copy of them.
     */
    fun jobSettingSupportJson(reason: String = ""): String = JSONObject().apply {
        put("setting", "margins")
        put("attribute", "media-col")
        put("available", statedOnEveryEdge)
        put("choosable", statedOnEveryEdge)
        put("values", JSONArray(MEDIA_COL_MARGIN_MEMBERS))
        put("minMarginsHundredthsOfMm", JSONObject().apply {
            minima().forEach { (edge, value) ->
                if (value == null) put(edge, JSONObject.NULL) else put(edge, value)
            }
        })
        put("marginValuesHundredthsOfMm", JSONObject().apply {
            for (edge in EDGES) put(edge, JSONArray(offered(edge)))
        })
        put("marginUnit", UNIT)
        put("reason", reason)
    }.toString()

    companion object {
        const val UNIT = "hundredthsOfMm"
        const val EDGE_TOP = "top"
        const val EDGE_BOTTOM = "bottom"
        const val EDGE_LEFT = "left"
        const val EDGE_RIGHT = "right"

        /** The four edges, in the order the engine writes them into media-col. */
        val EDGES = listOf(EDGE_TOP, EDGE_BOTTOM, EDGE_LEFT, EDGE_RIGHT)

        /** The edge name a person reads, so a sentence about the top edge does not say "top". */
        fun edgeNameAr(edge: String): String = when (edge) {
            EDGE_TOP -> "أعلى"
            EDGE_BOTTOM -> "أسفل"
            EDGE_LEFT -> "يسار"
            EDGE_RIGHT -> "يمين"
            else -> edge
        }

        /** The media-col members the four margins travel as, in the engine's own order. */
        val MEDIA_COL_MARGIN_MEMBERS = listOf(
            "media-top-margin",
            "media-bottom-margin",
            "media-left-margin",
            "media-right-margin"
        )

        /** The same values on all four edges, which is what a printer with one advertised margin says. */
        fun everywhere(values: List<Int>): MarginValues =
            MarginValues(values, values, values, values)

        /** The one conversion from what a control shows to what the engine sends, done exactly once. */
        fun hundredthsOf(mm: Double): Int = Math.round(mm * 100.0).toInt()

        /** The one conversion the other way, for display: 847 is 8.47 mm, not 8 and not 9. */
        fun mmText(hundredths: Int): String {
            val whole = hundredths / 100
            val rest = hundredths % 100
            return when {
                rest == 0 -> whole.toString()
                rest % 10 == 0 -> "$whole.${rest / 10}"
                else -> "$whole.${rest.toString().padStart(2, '0')}"
            }
        }
    }
}

/**
 * Spec 34.26: what a capability read stored about the printer's margin sets, or why it stored nothing.
 *
 * [values] is null when the printer did not state a value on all four edges. [reason] is then the
 * sentence a screen shows instead of a dead control - the same shape the engine's own row uses, because
 * the app and the engine must not describe the same silence in two different ways.
 */
data class MarginReport(
    val values: MarginValues?,
    val reason: String,
    val verifiedAt: Long? = null
) {
    val available: Boolean get() = values != null && values.statedOnEveryEdge
}

/**
 * Spec 34.26: the margin sets in capabilitiesJson, read and written in one place.
 *
 * The keys are the engine's own names (marginValuesHundredthsOfMm, minMarginsHundredthsOfMm, marginUnit)
 * so a reader of the row sees the same words the capability reply used. The unit is written explicitly
 * and checked on read: a row that says anything other than hundredths is not read as if it said
 * hundredths, because a millimetre number in a hundredths field is a valid integer that means a
 * hundred times too little.
 */
object Margins {
    const val VALUES_KEY = "marginValuesHundredthsOfMm"
    const val MINIMA_KEY = "minMarginsHundredthsOfMm"
    const val UNIT_KEY = "marginUnit"
    const val REASON_KEY = "marginsReason"
    const val CHECKED_KEY = "marginsCheckedAt"

    private const val NO_VALUES_REASON =
        "This printer did not state the margins it can print to on all four edges, so no margin can be offered."

    /** The margin sets this row stored, or a report saying why there are none. */
    fun stored(capabilitiesJson: String): MarginReport {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull()
            ?: return MarginReport(null, NO_VALUES_REASON)
        val unit = if (obj.has(UNIT_KEY) && !obj.isNull(UNIT_KEY)) obj.optString(UNIT_KEY) else null
        if (unit != null && unit != MarginValues.UNIT) {
            // A row in any other unit is refused rather than converted: the number would be right and
            // the meaning wrong, which is the one failure a unit key exists to stop.
            return MarginReport(
                null,
                "This printer's margins were recorded in '$unit', which this app cannot read as hundredths of a millimetre, so no margin can be offered."
            )
        }
        val values = obj.optJSONObject(VALUES_KEY)?.let { row ->
            MarginValues(
                top = ints(row, MarginValues.EDGE_TOP),
                bottom = ints(row, MarginValues.EDGE_BOTTOM),
                left = ints(row, MarginValues.EDGE_LEFT),
                right = ints(row, MarginValues.EDGE_RIGHT)
            )
        }
        if (values == null || !values.statedOnEveryEdge) {
            val reason = if (obj.has(REASON_KEY) && !obj.isNull(REASON_KEY)) {
                obj.optString(REASON_KEY)
            } else {
                NO_VALUES_REASON
            }
            return MarginReport(null, reason, checkedAt(obj))
        }
        return MarginReport(values, "", checkedAt(obj))
    }

    /** True when this row has never had a margin read, so a read is worth one round trip. */
    fun needsRead(capabilitiesJson: String): Boolean {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return true
        return !obj.has(CHECKED_KEY)
    }

    /**
     * The row with the sets stored, every other key untouched. Null means there is nothing to write: a
     * report that states no values and carries no reason of its own would only replace what is there.
     */
    fun withValues(existing: String, report: MarginReport, at: Long): String? {
        if (report.values == null && report.reason.isEmpty()) return null
        val obj = runCatching {
            if (existing.isBlank()) JSONObject() else JSONObject(existing)
        }.getOrElse { JSONObject() }
        if (report.values == null) {
            obj.remove(VALUES_KEY)
            obj.remove(MINIMA_KEY)
            obj.put(UNIT_KEY, MarginValues.UNIT)
            obj.put(REASON_KEY, report.reason)
        } else {
            obj.put(VALUES_KEY, JSONObject().apply {
                for (edge in MarginValues.EDGES) put(edge, JSONArray(report.values.offered(edge)))
            })
            obj.put(MINIMA_KEY, JSONObject().apply {
                report.values.minima().forEach { (edge, value) ->
                    if (value == null) put(edge, JSONObject.NULL) else put(edge, value)
                }
            })
            obj.put(UNIT_KEY, MarginValues.UNIT)
            obj.remove(REASON_KEY)
        }
        obj.put(CHECKED_KEY, at)
        return obj.toString()
    }

    /**
     * The sets from the attribute rows a Get-Printer-Attributes answer carried, read the way the engine
     * reads them: one integer list per edge, in reported order, nothing derived.
     */
    fun fromAttributes(rows: List<Pair<String, String>>): MarginReport {
        fun edge(name: String): List<Int> = rows
            .filter { it.first.trim().equals(name, ignoreCase = true) }
            .flatMap { it.second.split(',', ';', '\n', '[', ']', ' ') }
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it >= 0 }
            .distinct()

        val values = MarginValues(
            top = edge("media-top-margin-supported"),
            bottom = edge("media-bottom-margin-supported"),
            left = edge("media-left-margin-supported"),
            right = edge("media-right-margin-supported")
        )
        if (!values.statedOnEveryEdge) {
            val stated = MarginValues.EDGES.filter { values.offered(it).isNotEmpty() }
            val reason = if (stated.isEmpty()) {
                "This printer did not report any margin it can print to, so no margin can be offered."
            } else {
                val missing = MarginValues.EDGES.filter { values.offered(it).isEmpty() }
                "This printer reported margins for ${stated.joinToString(", ")}, but not for ${missing.joinToString(", ")}, so a margin for every edge cannot be offered."
            }
            return MarginReport(null, reason)
        }
        return MarginReport(values, "")
    }

    private fun ints(obj: JSONObject, edge: String): List<Int> {
        val array = obj.optJSONArray(edge) ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.optInt(index, -1).takeIf { it >= 0 }
        }.distinct()
    }

    private fun checkedAt(obj: JSONObject): Long? =
        if (obj.has(CHECKED_KEY) && !obj.isNull(CHECKED_KEY)) obj.optLong(CHECKED_KEY) else null
}
