package com.mtolba.printerhubpro.core.web

import java.security.MessageDigest

/**
 * Brute-force protection for the local web service's pairing code (a 6-digit secret).
 *
 * Two limits, both counted per failed code attempt at /api/session:
 *  - per source address: [maxFailuresPerSource] failures inside [failureWindowMs] lock that source out
 *    for [lockoutMs]; while locked, even the right code is refused;
 *  - per code: [maxFailuresPerCode] failures from anywhere on the current code mean the code is
 *    thrown away ([Outcome.rotateCode]), so a spread-out guess cannot keep hammering one code.
 *
 * Pure Kotlin with an injectable clock, so it is unit-testable without sockets or Android.
 */
class WebPairingGuard(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxFailuresPerSource: Int = 5,
    private val failureWindowMs: Long = 60_000L,
    private val lockoutMs: Long = 5 * 60_000L,
    private val maxFailuresPerCode: Int = 10
) {
    data class Outcome(val lockedOut: Boolean, val rotateCode: Boolean)

    private val failuresBySource = HashMap<String, ArrayDeque<Long>>()
    private val lockedUntilBySource = HashMap<String, Long>()
    private var failuresOnCurrentCode = 0

    @Synchronized
    fun isLockedOut(source: String): Boolean {
        val until = lockedUntilBySource[key(source)] ?: return false
        if (clock() >= until) {
            lockedUntilBySource.remove(key(source))
            failuresBySource.remove(key(source))
            return false
        }
        return true
    }

    /** Records one wrong code. Tells the caller whether this source is now locked and whether the code must be replaced. */
    @Synchronized
    fun recordFailure(source: String): Outcome {
        val now = clock()
        val k = key(source)
        val stamps = failuresBySource.getOrPut(k) { ArrayDeque() }
        while (stamps.isNotEmpty() && stamps.first() <= now - failureWindowMs) stamps.removeFirst()
        stamps.addLast(now)
        val locked = stamps.size >= maxFailuresPerSource
        if (locked) lockedUntilBySource[k] = now + lockoutMs
        failuresOnCurrentCode += 1
        val rotate = failuresOnCurrentCode >= maxFailuresPerCode
        if (rotate) failuresOnCurrentCode = 0
        return Outcome(lockedOut = locked, rotateCode = rotate)
    }

    @Synchronized
    fun recordSuccess(source: String) {
        failuresBySource.remove(key(source))
        failuresOnCurrentCode = 0
    }

    /** A new code starts with a clean per-code count; per-source lockouts stay in force. */
    @Synchronized
    fun codeRotated() {
        failuresOnCurrentCode = 0
    }

    @Synchronized
    fun clear() {
        failuresBySource.clear()
        lockedUntilBySource.clear()
        failuresOnCurrentCode = 0
    }

    private fun key(source: String) = source.ifBlank { "unknown" }

    companion object {
        /** Comparison that does not stop at the first differing byte. A blank expected code never matches. */
        fun codesMatch(expected: String, provided: String): Boolean {
            if (expected.isEmpty()) return false
            return MessageDigest.isEqual(
                expected.toByteArray(Charsets.UTF_8),
                provided.toByteArray(Charsets.UTF_8)
            )
        }
    }
}
