package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds the `trayStatusJson` array stored on a printer.
 *
 * Input tray entry (no "kind"): {source, state, levelPercent, sourceProtocol, mediaName?, mediaType?}
 * Output bin entry:             {kind:"output", name, state, freePercent, sourceProtocol}
 *
 * mediaName/mediaType are omitted when blank (never an empty placeholder). Output bin state is one of
 * READY, NEAR_FULL, FULL, UNKNOWN, NOT_REPORTED; freePercent is -1 when not reported.
 */
internal fun buildTrayStatusJson(
    trays: List<RustNetBridge.MergedTray>,
    outputTrays: List<com.mtolba.printerhubpro.nativecore.MergedOutputTray>,
    mediaColReady: List<RustNetBridge.MediaColReadyEntry> = emptyList()
): String = JSONArray().apply {
    trays.forEach { tray ->
        put(
            JSONObject().apply {
                put("source", tray.source)
                put("state", tray.state)
                put("levelPercent", tray.levelPercent)
                put("sourceProtocol", tray.sourceProtocol)
                if (tray.mediaName.isNotBlank()) put("mediaName", tray.mediaName)
                if (tray.mediaType.isNotBlank()) put("mediaType", tray.mediaType)
                // Only a weight the printer reported for this exact source. No match = key absent = Unknown.
                mediaColReady.firstOrNull { it.mediaSource.equals(tray.source.trim(), ignoreCase = true) }
                    ?.mediaWeightGsm?.let { put("mediaWeightGsm", it) }
            }
        )
    }
    outputTrays.forEach { bin ->
        put(
            JSONObject().apply {
                put("kind", "output")
                put("name", bin.name)
                put("state", bin.state)
                put("freePercent", bin.freePercent)
                put("sourceProtocol", bin.sourceProtocol)
            }
        )
    }
}.toString()
