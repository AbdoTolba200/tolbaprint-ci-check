package com.mtolba.printerhubpro.printing

/**
 * Spec 43: per-job secure-print PIN and hold-until, kept IN MEMORY ONLY, keyed by the
 * print request trace id. Never written to Room, DataStore, exports or job history, never
 * part of PrintPayload (which is persisted with jobs). Entries expire (default 10 min)
 * and are capped; a process kill drops them, which is the intended behaviour.
 */
class SecurePrintStore(
    private val ttlMs: Long = 10L * 60 * 1000,
    private val maxEntries: Int = 20,
    private val clock: () -> Long = System::currentTimeMillis
) {
    data class Entry(val pin: String, val holdUntil: String, val expiresAtMs: Long) {
        override fun toString() = "SecurePrintEntry(pin=<redacted>, holdUntil=$holdUntil)"
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    // Trace ids a secure print was requested for. Unlike `entries` this is NOT purged by the
    // TTL: a job that waited in the print lane past the TTL must be refused as "credentials
    // lost", not sent open because the PIN silently vanished. Only an explicit clear removes it.
    private val requested = LinkedHashSet<String>()

    /** Same rules as the Rust encoder: 1..255 printable ASCII, or the PIN is rejected (never altered). */
    fun isValidPin(pin: String): Boolean =
        pin.isNotEmpty() && pin.length <= 255 && pin.all { it.code in 0x20..0x7E }

    fun isValidHold(token: String): Boolean =
        token.isEmpty() || (token.length <= 255 && token.all { it in 'a'..'z' || it in '0'..'9' || it == '-' })

    /** Returns false (stores nothing) for a blank trace id or invalid values. */
    fun put(traceId: String, pin: String, holdUntil: String = ""): Boolean = synchronized(lock) {
        if (traceId.isBlank() || !isValidHold(holdUntil) || (pin.isNotEmpty() && !isValidPin(pin))) return false
        if (pin.isEmpty() && holdUntil.isEmpty()) return false
        purgeExpired()
        entries.remove(traceId)
        entries[traceId] = Entry(pin, holdUntil, clock() + ttlMs)
        while (entries.size > maxEntries) entries.remove(entries.keys.first())
        requested.remove(traceId)
        requested.add(traceId)
        while (requested.size > MAX_REQUESTED) requested.remove(requested.first())
        true
    }

    /** True when [put] succeeded for this trace id and it was not cleared since, even if the entry expired. */
    fun wasRequested(traceId: String): Boolean = synchronized(lock) { traceId in requested }

    fun peek(traceId: String): Entry? = synchronized(lock) {
        purgeExpired()
        entries[traceId]
    }

    fun clear(traceId: String) { synchronized(lock) { entries.remove(traceId); requested.remove(traceId) } }
    fun clearAll() { synchronized(lock) { entries.clear(); requested.clear() } }
    fun size(): Int = synchronized(lock) { purgeExpired(); entries.size }

    private companion object {
        const val MAX_REQUESTED = 200
    }

    private fun purgeExpired() {
        val now = clock()
        entries.entries.removeAll { it.value.expiresAtMs <= now }
    }
}
