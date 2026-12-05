package com.mtolba.printerhubpro.security

import java.util.Locale

/**
 * Spec 42.5: every trust decision about a printer certificate is recorded in the operations log:
 * the user trusting a fingerprint, a connection refused because the fingerprint changed, a pin cleared.
 * Entries hold the host, port, decision and a SHA-256 fingerprint (never a credential). The newest
 * [MAX_ENTRIES] are kept. The sink is injectable so the log can be persisted without touching this logic.
 */
object TlsDecisionLog {
    const val MAX_ENTRIES = 200

    enum class Decision {
        TRUSTED_BY_USER, REFUSED_FINGERPRINT_CHANGED, PIN_CLEARED, TRUST_NOT_STORED,
        // The pin is stored but the engine was never told about it, so nothing is enforced.
        PIN_NOT_ENFORCED,
        PLAINTEXT_ALLOWED_BY_USER, PLAINTEXT_ALLOWANCE_REMOVED, PLAINTEXT_DOCUMENT_SENT
    }

    data class Entry(val atMs: Long, val host: String, val port: Int, val decision: Decision, val fingerprint: String)

    private val entries = ArrayList<Entry>()
    @Volatile var sink: ((Entry) -> Unit)? = null

    @Synchronized fun record(
        host: String,
        port: Int,
        decision: Decision,
        fingerprint: String,
        atMs: Long = System.currentTimeMillis()
    ): Entry {
        val entry = Entry(atMs, host.trim().trimEnd('.').lowercase(Locale.US), port, decision, fingerprint.filter { it.isLetterOrDigit() }.lowercase(Locale.US))
        entries.add(entry)
        while (entries.size > MAX_ENTRIES) entries.removeAt(0)
        sink?.invoke(entry)
        return entry
    }

    @Synchronized fun all(): List<Entry> = entries.toList()

    /** Puts saved entries back at start-up, before the sink is attached. Does not call the sink. */
    @Synchronized fun restore(saved: List<Entry>) {
        entries.clear()
        entries.addAll(saved.takeLast(MAX_ENTRIES))
    }

    @Synchronized fun clearForTest() { entries.clear(); sink = null }

    /** One log line, stable for export and for matching in tests. */
    fun line(entry: Entry): String =
        "${entry.atMs} tls ${entry.decision.name} ${entry.host}:${entry.port} sha256=${entry.fingerprint}"
}
