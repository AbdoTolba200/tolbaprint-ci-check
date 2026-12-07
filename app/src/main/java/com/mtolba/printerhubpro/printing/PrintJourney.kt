package com.mtolba.printerhubpro.printing

/**
 * 37.5: where the journey lines go, and the last few of them kept so a screen or a bug report can read
 * the journey back.
 *
 * [JourneyLog] builds the line and refuses a malformed id; this writes it and keeps a short history, so
 * the print flow records a transition with one call and a test can read exactly what production wrote.
 * The default writer is the platform log. Nothing here decides what a step means - the caller says which
 * transition it is recording, because only the caller knows.
 */
object PrintJourney {

    private const val TAG = "TolbaJourney"
    private const val KEEP = 200

    private val lock = Any()
    private val kept = ArrayDeque<String>()

    /** Where each line goes. Replaced only by a test, or by a build that wants a different sink. */
    @Volatile
    var writer: (String) -> Unit = { line -> android.util.Log.i(TAG, line) }

    /**
     * One line for a transition, returned as written. Null when [correlationId] cannot be tied to a
     * journey: a malformed id writes nothing rather than a line under an invented one.
     */
    fun record(
        correlationId: String?,
        step: JourneyLog.Step,
        outcome: String,
        printerId: String? = null,
        detail: String? = null
    ): String? {
        val line = JourneyLog.line(correlationId, step, outcome, printerId, detail) ?: return null
        synchronized(lock) {
            kept.addLast(line)
            while (kept.size > KEEP) kept.removeFirst()
        }
        writer(line)
        return line
    }

    /** The lines written so far, oldest first. */
    fun recent(): List<String> = synchronized(lock) { kept.toList() }

    /** Drops the history. For a test that must read only its own journey. */
    fun clear() = synchronized(lock) { kept.clear() }
}
