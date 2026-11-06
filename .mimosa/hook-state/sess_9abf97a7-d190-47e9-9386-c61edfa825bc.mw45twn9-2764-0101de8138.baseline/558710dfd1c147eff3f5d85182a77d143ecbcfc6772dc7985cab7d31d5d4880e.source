package com.mtolba.printerhubpro.core

import java.util.concurrent.ConcurrentHashMap

object DiagnosticsEngine {

    data class TraceRecord(
        val traceId: String,
        val timestamp: Long,
        val layer: String,
        val message: String,
        val data: Map<String, String> = emptyMap()
    )

    private const val maxRecordsPerTrace = 240
    private val traces = ConcurrentHashMap<String, MutableList<TraceRecord>>()

    fun log(
        traceId: String,
        layer: String,
        message: String,
        data: Map<String, String> = emptyMap()
    ) {
        val cleanTrace = traceId.trim().ifBlank { "TRACE_${System.currentTimeMillis()}" }
        val list = traces.getOrPut(cleanTrace) { mutableListOf() }
        synchronized(list) {
            list += TraceRecord(
                traceId = cleanTrace,
                timestamp = System.currentTimeMillis(),
                layer = layer,
                message = message,
                data = data
            )
            if (list.size > maxRecordsPerTrace) {
                val overflow = list.size - maxRecordsPerTrace
                repeat(overflow) { list.removeAt(0) }
            }
        }
    }

    fun trace(traceId: String): List<TraceRecord> {
        val key = traceId.trim()
        val list = traces[key] ?: return emptyList()
        synchronized(list) {
            return list.toList()
        }
    }

    fun latest(limit: Int = 200): List<TraceRecord> {
        return traces.values
            .flatMap { records -> synchronized(records) { records.toList() } }
            .sortedByDescending { it.timestamp }
            .take(limit.coerceIn(1, 1000))
    }

    fun asText(traceId: String): String {
        return trace(traceId).joinToString("\n") { record ->
            val kv = if (record.data.isEmpty()) "" else " ${record.data.entries.joinToString(" ") { (k, v) -> "$k=$v" }}"
            "${record.timestamp} [${record.layer}] ${record.message}$kv"
        }
    }
}