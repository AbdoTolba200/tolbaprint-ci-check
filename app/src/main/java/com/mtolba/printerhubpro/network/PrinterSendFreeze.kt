package com.mtolba.printerhubpro.network

/**
 * Spec 34.13: when a printer stops answering, new units are not sent to it, and nothing already sent is assumed
 * to have failed. A freeze expires on its own ([DEFAULT_TTL_MS]) so a printer is never blocked forever, and the
 * user can lift it. Pure: the clock is a parameter.
 */
object PrinterSendFreeze {
    const val DEFAULT_TTL_MS = 10 * 60 * 1000L

    const val NOT_ASSUMED =
        "Jobs already sent to this printer may still print. They were not assumed to have failed."

    data class Freeze(val printerId: String, val reason: String, val sinceMs: Long, val untilMs: Long)

    private val frozen = LinkedHashMap<String, Freeze>()

    @Synchronized fun freeze(
        printerId: String,
        reason: String,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = DEFAULT_TTL_MS
    ): Freeze {
        val f = Freeze(printerId, reason, nowMs, nowMs + ttlMs.coerceAtLeast(1L))
        frozen[printerId] = f
        return f
    }

    @Synchronized fun unfreeze(printerId: String): Boolean = frozen.remove(printerId) != null

    /** The active freeze for [printerId], or null. An expired freeze is removed here. */
    @Synchronized fun active(printerId: String, nowMs: Long = System.currentTimeMillis()): Freeze? {
        val f = frozen[printerId] ?: return null
        if (nowMs >= f.untilMs) {
            frozen.remove(printerId)
            return null
        }
        return f
    }

    @Synchronized fun all(nowMs: Long = System.currentTimeMillis()): List<Freeze> =
        frozen.keys.toList().mapNotNull { active(it, nowMs) }

    @Synchronized fun clearForTest() { frozen.clear() }
}
