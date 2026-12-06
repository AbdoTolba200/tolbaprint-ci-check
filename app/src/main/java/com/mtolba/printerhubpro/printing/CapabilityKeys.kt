package com.mtolba.printerhubpro.printing

import org.json.JSONArray
import org.json.JSONObject

/**
 * Spec 8.30 media-default: the capability JSON keys exist once, here.
 *
 * capabilitiesJson is one weakly typed blob per printer stamped with its own source and time, so a
 * misspelt key would pass silently and a size would read as the printer's default when nobody said
 * so. The writer ([writeReportedMediaDefault], called by the state engine) and the reader
 * ([reportedMediaDefault], called by the brain facts) both go through these constants, and
 * ReportedDefaultMediaTest writes a value through the writer and reads it back through the reader
 * so the two sides cannot drift apart.
 */
object CapabilityKeys {
    /** The printer's own default media, exactly as the IPP answer carried it (media-default). */
    const val IPP_MEDIA_DEFAULT = "ippMediaDefault"

    /** The same default in IPP's collection form (media-col-default), when it was reported. */
    const val IPP_MEDIA_COL_DEFAULT = "ippMediaColDefault"

    /** Where the two values above came from. A default is only ever claimed with a source. */
    const val IPP_MEDIA_DEFAULT_SOURCE = "ippMediaDefaultSource"

    /** When the printer answered with it. */
    const val IPP_MEDIA_DEFAULT_VERIFIED_AT = "ippMediaDefaultVerifiedAt"

    /** Spec 31.3: the media the printer says is loaded right now (IPP media-ready). */
    const val IPP_MEDIA_READY = "ippMediaReady"

    /** Where that list came from. A loaded-media list is only ever shown with a source. */
    const val IPP_MEDIA_READY_SOURCE = "ippMediaReadySource"

    /** When the printer answered with it. */
    const val IPP_MEDIA_READY_VERIFIED_AT = "ippMediaReadyVerifiedAt"

    /** The only source this app can honestly name: the printer's own Get-Printer-Attributes reply. */
    const val SOURCE_IPP_GET_PRINTER_ATTRIBUTES = "IPP_GET_PRINTER_ATTRIBUTES"
}

/**
 * The printer's reported default media, or an unreported one. [reported] is the only thing callers
 * may branch on: a default that was never reported is not "unknown, pick a supported size", it is
 * simply absent, and nothing may present a chosen size as the printer's default.
 */
data class ReportedMediaDefault(
    val media: String,
    val mediaCol: String,
    val source: String,
    val verifiedAtMs: Long
) {
    val reported: Boolean get() = media.isNotEmpty() && source.isNotEmpty()

    companion object {
        val NONE = ReportedMediaDefault("", "", "", 0L)
    }
}

/**
 * Writes the printer's reported default media into [obj]. Nothing is written when the printer
 * reported none: a missing key reads back as unreported, which is the truth, and there is no key
 * to mistake for a claim later.
 */
fun writeReportedMediaDefault(
    obj: JSONObject,
    media: String,
    mediaCol: String,
    verifiedAtMs: Long
) {
    val default = media.trim()
    if (default.isEmpty()) return
    obj.put(CapabilityKeys.IPP_MEDIA_DEFAULT, default)
    val col = mediaCol.trim()
    if (col.isNotEmpty()) obj.put(CapabilityKeys.IPP_MEDIA_COL_DEFAULT, col)
    obj.put(CapabilityKeys.IPP_MEDIA_DEFAULT_SOURCE, CapabilityKeys.SOURCE_IPP_GET_PRINTER_ATTRIBUTES)
    obj.put(CapabilityKeys.IPP_MEDIA_DEFAULT_VERIFIED_AT, verifiedAtMs)
}

/**
 * Reads the printer's reported default media back out of capabilitiesJson. Anything unreadable,
 * blank, or written without a source reads as [ReportedMediaDefault.NONE].
 */
fun reportedMediaDefault(capabilitiesJson: String): ReportedMediaDefault {
    if (capabilitiesJson.isBlank()) return ReportedMediaDefault.NONE
    val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return ReportedMediaDefault.NONE
    val media = obj.optString(CapabilityKeys.IPP_MEDIA_DEFAULT).trim()
    val source = obj.optString(CapabilityKeys.IPP_MEDIA_DEFAULT_SOURCE).trim()
    if (media.isEmpty() || source.isEmpty()) return ReportedMediaDefault.NONE
    return ReportedMediaDefault(
        media = media,
        mediaCol = obj.optString(CapabilityKeys.IPP_MEDIA_COL_DEFAULT).trim(),
        source = source,
        verifiedAtMs = obj.optLong(CapabilityKeys.IPP_MEDIA_DEFAULT_VERIFIED_AT, 0L)
    )
}

/**
 * Spec 31.3: the media the printer says is loaded right now, or an unreported list. An empty list
 * with no source is "the printer did not say", never "nothing is loaded".
 */
data class ReportedLoadedMedia(
    val media: List<String>,
    val source: String,
    val verifiedAtMs: Long
) {
    val reported: Boolean get() = media.isNotEmpty() && source.isNotEmpty()

    companion object {
        val NONE = ReportedLoadedMedia(emptyList(), "", 0L)
    }
}

/** Writes the printer's loaded-media list. Nothing is written when it reported none. */
fun writeReportedMediaReady(obj: JSONObject, media: List<String>, verifiedAtMs: Long) {
    val loaded = media.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (loaded.isEmpty()) return
    obj.put(CapabilityKeys.IPP_MEDIA_READY, JSONArray(loaded))
    obj.put(CapabilityKeys.IPP_MEDIA_READY_SOURCE, CapabilityKeys.SOURCE_IPP_GET_PRINTER_ATTRIBUTES)
    obj.put(CapabilityKeys.IPP_MEDIA_READY_VERIFIED_AT, verifiedAtMs)
}

/** Reads the loaded-media list back. Anything unreadable, empty or sourceless reads as [ReportedLoadedMedia.NONE]. */
fun reportedLoadedMedia(capabilitiesJson: String): ReportedLoadedMedia {
    if (capabilitiesJson.isBlank()) return ReportedLoadedMedia.NONE
    val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return ReportedLoadedMedia.NONE
    val source = obj.optString(CapabilityKeys.IPP_MEDIA_READY_SOURCE).trim()
    val array = obj.optJSONArray(CapabilityKeys.IPP_MEDIA_READY) ?: return ReportedLoadedMedia.NONE
    val media = buildList {
        for (i in 0 until array.length()) {
            val value = array.optString(i).trim()
            if (value.isNotEmpty()) add(value)
        }
    }
    if (media.isEmpty() || source.isEmpty()) return ReportedLoadedMedia.NONE
    return ReportedLoadedMedia(media, source, obj.optLong(CapabilityKeys.IPP_MEDIA_READY_VERIFIED_AT, 0L))
}
