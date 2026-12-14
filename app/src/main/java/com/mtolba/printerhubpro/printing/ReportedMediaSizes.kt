package com.mtolba.printerhubpro.printing

import android.print.PrintAttributes
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * 6.3: the media sizes the PRINTER reported, kept as the printer said them.
 *
 * The app's stored capability list (`supportedPaperSizes`) holds four canonical names, because
 * every reader of that column maps a token onto a `PaperSize` enum value. That is fine for the
 * app's own flow and useless for the system print dialog, which can express far more paper than
 * four names: a printer that reports B5, executive or A3 was described to the dialog as if it
 * could only do A4, letter, legal and A5.
 *
 * So the raw keywords are stored verbatim, under [STORAGE_KEY], exactly like the scaling keywords
 * (ippScalingKeywordsReported): never mapped, never reordered, nothing added. A row written before
 * this key existed has no such list and keeps reading its four canonical names, so nothing stored
 * is rewritten and no existing printer loses a capability.
 *
 * A PWG keyword is self-describing - `iso_b5_176x250mm`, `na_letter_8.5x11in` - so the size is
 * built from the dimensions the printer itself printed in the keyword. A keyword with no
 * dimensions and no known name is not guessed at: it resolves to null and is not advertised.
 */
object ReportedMediaSizes {
    const val STORAGE_KEY = "ippMediaKeywordsReported"

    /**
     * 34.26: the millimetres of every media size the printer reported, keyed by the keyword it reported
     * them under. Written once, where the capability reply is parsed and the dimensions are still
     * numbers, and read by the submit path through [millimetres] - never derived there.
     *
     * The write lives with the parse on purpose. The flattened attribute rows carry names and values,
     * not a collection's structure, and a size reconstructed from that lossy shape would be a second
     * source for a number the reply already stated exactly.
     */
    const val MILLIMETRES_KEY = "ippMediaSizesWithMm"

    /**
     * The row with every reported size's millimetres stored: {"keyword": "...", "widthMm": 210,
     * "heightMm": 297}. Null when nothing was reported, so silence never erases a true size.
     */
    fun withMillimetres(existing: String, sizes: List<MediaSizeMillimetres>, at: Long): String? {
        if (sizes.isEmpty()) return null
        val obj = runCatching {
            if (existing.isBlank()) JSONObject() else JSONObject(existing)
        }.getOrElse { JSONObject() }
        obj.put(MILLIMETRES_KEY, JSONArray().apply {
            sizes.filter { it.widthMm > 0 && it.heightMm > 0 }.forEach { size ->
                put(JSONObject().apply {
                    put("keyword", size.keyword)
                    put("widthMm", size.widthMm)
                    put("heightMm", size.heightMm)
                })
            }
        })
        obj.put("ippMediaSizesVerifiedAt", at)
        return obj.toString()
    }

    /**
     * 34.26: the millimetres in a capability reply, from the `supportedMediaSizes` array the engine
     * answers with: {"name": "iso_a4_210x297mm", "widthMm": 210, "heightMm": 297}. A size the reply
     * states without dimensions is not carried, because a keyword with no size is not a size.
     */
    fun millimetresFromReply(replyJson: String): List<MediaSizeMillimetres> {
        val root = runCatching { JSONObject(replyJson) }.getOrNull() ?: return emptyList()
        val capabilities = root.optJSONObject("capabilities") ?: return emptyList()
        val array = capabilities.optJSONArray("supportedMediaSizes") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val keyword = item.optString("name", "").trim()
            val width = item.optInt("widthMm", 0)
            val height = item.optInt("heightMm", 0)
            if (keyword.isEmpty() || width <= 0 || height <= 0) return@mapNotNull null
            MediaSizeMillimetres(keyword, width, height)
        }.distinctBy { it.keyword.lowercase() }
    }

    /**
     * The millimetres the printer reported for the paper this job is sending: [wire] (the printer's own
     * keyword), or [fallback] (the app's own name for the size) when there is no wire keyword to send;
     * each is tried as written and then as a canonical paper size (MediaSizeKey), because the app's name
     * for the paper is not the keyword the printer reported. Null means the row has nothing
     * for that paper - a custom size, a name the printer stated without dimensions, or a row written
     * before this key existed - and the caller must then refuse rather than guess.
     */
    fun millimetres(capabilitiesJson: String, wire: String, fallback: String = ""): MediaSizeMillimetres? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        val array = obj.optJSONArray(MILLIMETRES_KEY) ?: return null
        val rows = (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            MediaSizeMillimetres(
                keyword = item.optString("keyword", ""),
                widthMm = item.optInt("widthMm", 0),
                heightMm = item.optInt("heightMm", 0)
            )
        }
        // The printer's own keyword when the job is sending one, the app's own name for the paper only
        // when there is no keyword to send. Never both: a wire keyword the row has nothing for is a paper
        // whose size is unknown, and answering it with the fallback's size would write one paper's
        // millimetres into another paper's media-col - the custom size would go out carrying A4's
        // dimensions. Row34_26MarginPayloadTest's refusal case is exactly that pair.
        val candidates = if (wire.trim().isNotEmpty()) {
            listOf(wire.trim())
        } else {
            listOf(fallback.trim()).filter { it.isNotEmpty() }
        }
        // As the printer spelled it first: an exact keyword match is the reported size itself.
        for (candidate in candidates) {
            rows.firstOrNull { it.keyword.equals(candidate, ignoreCase = true) && it.widthMm > 0 && it.heightMm > 0 }
                ?.let { return it }
        }
        // Then as a paper size, because the app's own name for the paper is never the keyword the printer
        // reported: "A4" has to reach the row that stored "iso_a4_210x297mm", and MediaSizeKey is the one
        // comparison that survives both spellings. Without this pass a margin is refused as if the printer
        // had never stated the size, on a row that states it.
        for (candidate in candidates) {
            val key = MediaSizeKey.canonical(candidate) ?: continue
            rows.firstOrNull {
                it.widthMm > 0 && it.heightMm > 0 && MediaSizeKey.canonical(it.keyword) == key
            }?.let { return it }
        }
        return null
    }

    /** The keywords exactly as the printer reported them, or null when this row never stored them. */
    fun storedKeywords(capabilitiesJson: String): List<String>? {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return null
        val arr = obj.optJSONArray(STORAGE_KEY) ?: return null
        val out = (0 until arr.length())
            .map { arr.optString(it).trim() }
            .filter { it.isNotBlank() }
            .distinct()
        return out.takeIf { it.isNotEmpty() }
    }

    /**
     * The keywords a printer reported, taken from the raw capability attributes
     * (`media-supported`), verbatim and in reported order. Null when the printer did not report it.
     */
    fun keywordsFrom(attributes: List<Pair<String, String>>): List<String>? = attributes
        .filter { it.first.equals("media-supported", ignoreCase = true) }
        .flatMap { it.second.split(',', ';', '\n', '[', ']', ' ') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .takeIf { it.isNotEmpty() }

    private val DIMENSIONS = Regex("""(\d+(?:\.\d+)?)x(\d+(?:\.\d+)?)(mm|in)$""")

    /**
     * The framework media size for a keyword, or null when the keyword does not say enough to
     * build one. Both the app's canonical names (A4, LETTER, ...) and PWG keywords resolve here.
     */
    fun resolve(keyword: String): PrintAttributes.MediaSize? {
        val raw = keyword.trim()
        if (raw.isEmpty()) return null
        val key = raw.lowercase(Locale.US)
        NAMED[key]?.let { return it }
        val match = DIMENSIONS.find(key) ?: return null
        val width = match.groupValues[1].toDoubleOrNull() ?: return null
        val height = match.groupValues[2].toDoubleOrNull() ?: return null
        val unit = match.groupValues[3]
        val widthMils = toMils(width, unit) ?: return null
        val heightMils = toMils(height, unit) ?: return null
        val label = if (unit == "mm") {
            "${trimNumber(width)}x${trimNumber(height)} mm"
        } else {
            "${trimNumber(width)}x${trimNumber(height)} in"
        }
        return PrintAttributes.MediaSize(raw, label, widthMils, heightMils)
    }

    private fun toMils(value: Double, unit: String): Int? {
        if (value <= 0) return null
        val mils = when (unit) {
            "mm" -> value * 1000.0 / 25.4
            "in" -> value * 1000.0
            else -> return null
        }
        return Math.round(mils).toInt().takeIf { it > 0 }
    }

    private fun trimNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    /** Named sizes whose keywords carry no dimensions. Anything else must be self-describing. */
    private val NAMED: Map<String, PrintAttributes.MediaSize> = mapOf(
        "a4" to PrintAttributes.MediaSize.ISO_A4,
        "a5" to PrintAttributes.MediaSize.ISO_A5,
        "a3" to PrintAttributes.MediaSize.ISO_A3,
        "letter" to PrintAttributes.MediaSize.NA_LETTER,
        "legal" to PrintAttributes.MediaSize.NA_LEGAL,
        "iso_a4" to PrintAttributes.MediaSize.ISO_A4,
        "iso_a5" to PrintAttributes.MediaSize.ISO_A5,
        "iso_a3" to PrintAttributes.MediaSize.ISO_A3,
        "iso_a6" to PrintAttributes.MediaSize.ISO_A6,
        "iso_b5" to PrintAttributes.MediaSize.ISO_B5,
        "jis_b5" to PrintAttributes.MediaSize.JIS_B5,
        "na_letter" to PrintAttributes.MediaSize.NA_LETTER,
        "na_legal" to PrintAttributes.MediaSize.NA_LEGAL,
        "na_ledger" to PrintAttributes.MediaSize.NA_LEDGER,
        "na_tabloid" to PrintAttributes.MediaSize.NA_TABLOID
    )
}

/** 34.26: one media size as the capability reply stated it, in millimetres. */
data class MediaSizeMillimetres(val keyword: String, val widthMm: Int, val heightMm: Int)
