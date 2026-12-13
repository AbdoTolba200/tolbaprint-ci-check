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
    //
    // 51.87: it is not EVICTED when it fills either. It used to drop the oldest id at
    // MAX_REQUESTED, which forgot an outstanding hold - and a forgotten hold reads as "no secure
    // print involved", so that job went out as an ordinary print. The fail-open this set exists to
    // prevent was reachable at capacity instead of only at expiry. A full registry now refuses the
    // new request ([declareHold] and [put] return false) and forgets nothing already in it.
    // Bounded by the process, which is the same lifetime as the credentials themselves.
    private val requested = LinkedHashSet<String>()

    /** Same rules as the Rust encoder: 1..255 printable ASCII, or the PIN is rejected (never altered). */
    fun isValidPin(pin: String): Boolean =
        pin.isNotEmpty() && pin.length <= 255 && pin.all { it.code in 0x20..0x7E }

    fun isValidHold(token: String): Boolean =
        token.isEmpty() || (token.length <= 255 && token.all { it in 'a'..'z' || it in '0'..'9' || it == '-' })

    /**
     * Returns false (stores nothing) for a blank trace id, invalid values, or a registry that is
     * full of outstanding requests - and a full registry is not made room for by eviction.
     */
    fun put(traceId: String, pin: String, holdUntil: String = ""): Boolean = synchronized(lock) {
        if (traceId.isBlank() || !isValidHold(holdUntil) || (pin.isNotEmpty() && !isValidPin(pin))) return false
        if (pin.isEmpty() && holdUntil.isEmpty()) return false
        if (!canRecord(traceId)) return false
        purgeExpired()
        entries.remove(traceId)
        entries[traceId] = Entry(pin, holdUntil, clock() + ttlMs)
        while (entries.size > maxEntries) entries.remove(entries.keys.first())
        requested.remove(traceId)
        requested.add(traceId)
        true
    }

    /**
     * True when this trace id can be recorded: it is already known, or there is a free slot. Never
     * evicts to make room, because every id in there is an outstanding hold and forgetting one turns
     * a held job into an ordinary print.
     */
    private fun canRecord(traceId: String): Boolean =
        traceId in requested || requested.size < MAX_REQUESTED

    /** True when every slot holds an outstanding request, so a new one cannot be recorded. */
    fun isFull(): Boolean = synchronized(lock) { requested.size >= MAX_REQUESTED }

    /**
     * 51.87: record that this trace id was requested as a HELD job, before any credential exists.
     *
     * The gap this closes: the submit gate refuses a requested job whose PIN or hold token is gone, but
     * only for a trace id it was told about. A hold the printer cannot honour - refused, or a decision
     * still open - used to leave nothing behind, so the gate read the job as "no secure print involved"
     * and it went out as an ordinary print. Recording the intent first makes the refusal the gate's
     * answer rather than the caller's discipline. Like [put]'s set it is never purged by the TTL, and
     * only [clear] or [clearAll] removes it. Returns false for a blank trace id, and false when the
     * registry is full - where the old code evicted the oldest request and so forgot a live hold.
     */
    fun declareHold(traceId: String): Boolean = synchronized(lock) {
        if (traceId.isBlank()) return false
        if (!canRecord(traceId)) return false
        requested.remove(traceId)
        requested.add(traceId)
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
