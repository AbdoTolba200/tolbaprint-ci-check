package com.mtolba.printerhubpro.security

import java.io.File
import org.json.JSONObject

/**
 * Spec 22.1 bullet 9 / 42.5: keeps [TlsDecisionLog] across restarts. One JSON object per line, append-only,
 * newest [TlsDecisionLog.MAX_ENTRIES] read back. A line that cannot be read is skipped. Holds host, port, decision
 * and a SHA-256 fingerprint only, never a credential.
 */
class TlsDecisionFileSink(private val file: File) {
    @Synchronized fun append(entry: TlsDecisionLog.Entry) {
        runCatching {
            file.parentFile?.mkdirs()
            file.appendText(
                JSONObject()
                    .put("at", entry.atMs).put("host", entry.host).put("port", entry.port)
                    .put("decision", entry.decision.name).put("fp", entry.fingerprint)
                    .toString() + "\n"
            )
        }
    }

    @Synchronized fun load(): List<TlsDecisionLog.Entry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines().mapNotNull { line ->
                runCatching {
                    val o = JSONObject(line)
                    TlsDecisionLog.Entry(
                        o.getLong("at"), o.getString("host"), o.getInt("port"),
                        TlsDecisionLog.Decision.valueOf(o.getString("decision")), o.optString("fp")
                    )
                }.getOrNull()
            }.takeLast(TlsDecisionLog.MAX_ENTRIES)
        }.getOrDefault(emptyList())
    }

    /** Export text: one [TlsDecisionLog.line] per entry, oldest first. */
    fun exportText(): String = load().joinToString("\n") { TlsDecisionLog.line(it) }

    /** Reloads saved entries into the in-memory log and routes new ones here. Call once at start-up. */
    fun attach() {
        TlsDecisionLog.restore(load())
        TlsDecisionLog.sink = { append(it) }
    }
}
