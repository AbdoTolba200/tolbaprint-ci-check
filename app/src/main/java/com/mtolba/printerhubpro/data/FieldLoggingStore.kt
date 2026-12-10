package com.mtolba.printerhubpro.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val Context.fieldLogDataStore by preferencesDataStore(name = "tolbaprint_field_log")

/**
 * Spec 47.4: opt-in field logging. Default OFF.
 *
 * What a line may hold is the engine's rule, not this file's: `field_log.rs` keeps the protocol, the
 * protocol version and one result per stage, and has no field for an address, a printer name, a
 * message or any document content. This class carries the engine's JSON between calls and appends
 * the engine's lines to an app-private JSONL file. Nothing in the app uploads that file.
 */
class FieldLoggingStore(private val context: Context) {

    private object Keys {
        val enabled = booleanPreferencesKey("fieldLoggingEnabled")
    }

    /** The entries the engine has accepted this session, exactly as the engine exports them. */
    private var entriesJson: String = "[]"

    /** The last value [setEnabled] wrote, so [record] can refuse without a coroutine. Off until then. */
    @Volatile
    private var enabledNow: Boolean = false

    val enabled: Flow<Boolean> = context.fieldLogDataStore.data.map { it[Keys.enabled] ?: false }

    suspend fun setEnabled(value: Boolean) {
        enabledNow = value
        context.fieldLogDataStore.edit { it[Keys.enabled] = value }
    }

    /**
     * Appends one stage result and says whether it was kept. The engine refuses, and this returns
     * false having written nothing, while logging is off and when [stage] or [outcome] is outside
     * the engine's vocabulary.
     */
    fun record(protocol: String, protocolVersion: String?, stage: String, outcome: String): Boolean {
        val request = JSONObject().apply {
            put("enabled", enabledNow)
            put("entries", JSONArray(entriesJson))
            put("entry", JSONObject().apply {
                put("protocol", protocol)
                put("protocolVersion", protocolVersion ?: JSONObject.NULL)
                put("stage", stage)
                put("outcome", outcome)
            })
        }.toString()
        val updated = RustNetBridge.fieldLogRecord(request)
        if (updated.isEmpty()) return false
        val entries = JSONArray(updated)
        if (entries.length() == 0) return false
        val line = entries.optJSONObject(entries.length() - 1) ?: return false
        entriesJson = updated
        val file = logFile()
        if (file.length() > MAX_BYTES) rotate(file)
        file.appendText(line.toString() + "\n")
        return true
    }

    /** App-private destination for the engine's JSONL lines. */
    fun logFile(): File = File(context.filesDir, "field_log.jsonl")

    /** Oldest half discarded once the file passes [MAX_BYTES]; the newest lines are the ones worth keeping. */
    private fun rotate(file: File) {
        val lines = file.readLines()
        file.writeText(lines.drop(lines.size / 2).joinToString(separator = "\n", postfix = "\n"))
    }

    private companion object {
        const val MAX_BYTES = 256L * 1024L
    }
}
