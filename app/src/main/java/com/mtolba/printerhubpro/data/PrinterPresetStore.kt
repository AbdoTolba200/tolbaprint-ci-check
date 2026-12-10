package com.mtolba.printerhubpro.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/**
 * U-1 (spec §7): per-printer preset storage (Wave-2 bridge contract item 8).
 *
 * Stored as a JSON array under the DataStore key `printer_presets_<printerId>` —
 * no Room migration. Each preset carries the draft print-setup fields the Flutter
 * presets manager saves per printer:
 * {name, protocol?, paperSource?, copies?, orientation?, paperSize?, quality?,
 *  colorMode?, duplexMode?, mediaType?}.
 *
 * Capability enforcement is NOT done here: application runs the existing
 * [com.mtolba.printerhubpro.printing.PresetValidator] at apply time (see
 * PrinterRepository.applyPrinterPreset), so stored presets stay honest raw drafts.
 */
private val Context.printerPresetDataStore by preferencesDataStore(name = "tolbaprint_printer_presets")

data class PrinterPreset(
    val name: String,
    val protocol: String = "",
    val paperSource: String = "",
    val copies: Int = 0,
    val orientation: String = "",
    val paperSize: String = "",
    val quality: String = "",
    val colorMode: String = "",
    val duplexMode: String = "",
    val mediaType: String = "",
    /** What the printer reported when this preset was saved (see PresetCapabilityStamp); set by the repository, empty when unknown. */
    val capabilityStamp: String = ""
)

class PrinterPresetStore(private val context: Context) {

    private fun keyFor(printerId: String) = stringPreferencesKey("printer_presets_$printerId")

    /** Live list of presets for one printer (newest-saved last, names unique). */
    fun presets(printerId: String): Flow<List<PrinterPreset>> {
        return context.printerPresetDataStore.data.map { prefs ->
            presetsFromJson(prefs[keyFor(printerId)])
        }
    }

    suspend fun presetsOnce(printerId: String): List<PrinterPreset> {
        return presets(printerId).first()
    }

    /**
     * Upserts by preset name (trimmed, non-blank). Returns the resulting preset list.
     */
    suspend fun savePreset(printerId: String, preset: PrinterPreset): List<PrinterPreset> {
        val cleaned = preset.copy(name = preset.name.trim())
        // 50.95: a key, never a sentence. Every other refusal in this app leaves as a key and the screen words it in the
        // language on screen; a sentence written here could only ever speak Arabic.
        require(cleaned.name.isNotBlank()) { "PRESET_NAME_EMPTY" }
        var result: List<PrinterPreset> = emptyList()
        context.printerPresetDataStore.edit { prefs ->
            val existing = presetsFromJson(prefs[keyFor(printerId)])
                .filterNot { it.name == cleaned.name }
            result = existing + cleaned
            prefs[keyFor(printerId)] = presetsToJson(result).toString()
        }
        return result
    }

    /** Deletes by preset name; returns the remaining preset list. */
    suspend fun deletePreset(printerId: String, presetName: String): List<PrinterPreset> {
        var result: List<PrinterPreset> = emptyList()
        context.printerPresetDataStore.edit { prefs ->
            result = presetsFromJson(prefs[keyFor(printerId)])
                .filterNot { it.name == presetName.trim() }
            prefs[keyFor(printerId)] = presetsToJson(result).toString()
        }
        return result
    }

    companion object {
        /** Max presets stored per printer — keeps the JSON string bounded. */
        const val MAX_PRESETS_PER_PRINTER = 40

        /** Pure JSON array → presets (tolerant: corrupt rows are skipped, never crash). */
        fun presetsFromJson(raw: String?): List<PrinterPreset> {
            val text = raw.orEmpty().trim()
            if (text.isBlank()) return emptyList()
            val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
            return buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val name = obj.optString("name").trim()
                    if (name.isBlank()) continue
                    add(
                        PrinterPreset(
                            name = name,
                            protocol = obj.optString("protocol"),
                            paperSource = obj.optString("paperSource"),
                            copies = obj.optInt("copies", 0),
                            orientation = obj.optString("orientation"),
                            paperSize = obj.optString("paperSize"),
                            quality = obj.optString("quality"),
                            colorMode = obj.optString("colorMode"),
                            duplexMode = obj.optString("duplexMode"),
                            mediaType = obj.optString("mediaType"),
                            capabilityStamp = obj.optString("capabilityStamp")
                        )
                    )
                    if (size >= MAX_PRESETS_PER_PRINTER) break
                }
            }
        }

        /** Pure presets → JSON array (stable field order; name always present). */
        fun presetsToJson(presets: List<PrinterPreset>): JSONArray {
            return JSONArray().apply {
                presets.forEach { preset ->
                    put(
                        JSONObject().apply {
                            put("name", preset.name)
                            put("protocol", preset.protocol)
                            put("paperSource", preset.paperSource)
                            put("copies", preset.copies)
                            put("orientation", preset.orientation)
                            put("paperSize", preset.paperSize)
                            put("quality", preset.quality)
                            put("colorMode", preset.colorMode)
                            put("duplexMode", preset.duplexMode)
                            put("mediaType", preset.mediaType)
                            put("capabilityStamp", preset.capabilityStamp)
                        }
                    )
                }
            }
        }
    }
}
