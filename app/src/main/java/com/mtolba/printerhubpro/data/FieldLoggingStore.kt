package com.mtolba.printerhubpro.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

private val Context.fieldLogDataStore by preferencesDataStore(name = "tolbaprint_field_log")

/**
 * Spec 47.4: opt-in field logging. Default OFF. When on, the engine's FieldLogWriter lines
 * (protocol version + per-stage result, no user data, no document content) are appended to
 * an app-private JSONL file, rotated at 256 KiB by simple truncation of the oldest half.
 * The file never leaves the device except by an explicit user share action.
 */
class FieldLoggingStore(private val context: Context) {

    private object Keys {
        val enabled = booleanPreferencesKey("fieldLoggingEnabled")
    }

    val enabled: Flow<Boolean> = context.fieldLogDataStore.data.map { it[Keys.enabled] ?: false }

    suspend fun setEnabled(value: Boolean) {
        context.fieldLogDataStore.edit { it[Keys.enabled] = value }
    }

    /** App-private destination for the Rust writer's JSONL output. */
    fun logFile(): File = File(context.filesDir, "field_log.jsonl")
}
