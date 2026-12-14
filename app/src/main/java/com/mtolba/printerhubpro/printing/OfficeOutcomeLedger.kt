package com.mtolba.printerhubpro.printing

import java.util.concurrent.ConcurrentHashMap

/**
 * 8.30-8.32: the route a job actually ran, per printer and file name, so the note the screen reads says what
 * happened instead of what was predicted.
 *
 * The reason this is a class and not a map field: the entry has to be dropped when a new attempt for the same
 * printer and file begins. A repeat of the same file name - the ordinary way a person retries - was reading the
 * previous job's outcome as if it described the new one, which turns a recorded fact into a prediction wearing
 * its clothes. [beginAttempt] is called once per file, before any candidate protocol is tried, so from that
 * moment the note falls back to the decision for the job in hand.
 */
class OfficeOutcomeLedger {

    private val entries = ConcurrentHashMap<String, Map<String, Any?>>()

    fun record(printerId: String, fileName: String, outcome: OfficeRouteAttempts.Outcome) {
        // 50.85: the recorded answer is built by the outcome itself, so the key and its values are stored with
        // the sentence and a replay is worded by the app like a live answer.
        entries[key(printerId, fileName)] = OfficeRouteAttempts.replayPayload(outcome)
    }

    fun read(printerId: String, fileName: String): Map<String, Any?>? = entries[key(printerId, fileName)]

    /** A new attempt on this printer and file: whatever was recorded belongs to an older job. */
    fun beginAttempt(printerId: String, fileName: String) {
        entries.remove(key(printerId, fileName))
    }

    companion object {
        fun key(printerId: String, fileName: String): String = "$printerId|${fileName.trim()}"
    }
}
