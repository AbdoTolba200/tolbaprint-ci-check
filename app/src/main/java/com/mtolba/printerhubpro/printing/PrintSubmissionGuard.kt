package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Duplicate-submission guard shared by EVERY document entry point (printText,
 * printPreparedFiles, printFiles — and therefore printTestPage, printDiagnosticReport,
 * quickPrintText, reprintLastJob, printText/Files/PreparedFilesToFavorites,
 * submitCanonicalPrintPlan from the UI / PrintService / web console).
 *
 * Semantics (unchanged from the previous inline repository implementation, now
 * testable as production code):
 *  - one ACTIVE key = concurrent duplicates rejected;
 *  - a SUCCEEDED submission blocks the same key for [duplicateWindowMs] (rapid
 *    double-tap protection);
 *  - FAILED submissions (including timeouts) are never recorded as recent-successes,
 *    so an explicit user retry is possible — but nothing in the pipeline resubmits
 *    automatically and a timeout never mutates job state into a resubmit trigger.
 */
class PrintSubmissionGuard(
    private val duplicateWindowMs: Long = 7000L,
    private val maxRecentKeys: Int = 200,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val mutex = Mutex()
    private val activeKeys = mutableSetOf<String>()
    private val recentSuccessAt = linkedMapOf<String, Long>()

    suspend fun <T> run(key: String, block: suspend () -> Result<T>): Result<T> {
        val now = clock()
        var rejection: Result<T>? = null
        mutex.withLock {
            trimRecentSubmissions(now)
            val recentlySucceededAt = recentSuccessAt[key]
            when {
                key in activeKeys ->
                    rejection = Result.failure(
                        IllegalStateException("Duplicate print submission blocked: the same request is already running.")
                    )
                recentlySucceededAt != null && (now - recentlySucceededAt) < duplicateWindowMs ->
                    rejection = Result.failure(
                        IllegalStateException("Duplicate print submission blocked: this same request was sent a moment ago.")
                    )
                else -> activeKeys += key
            }
        }
        rejection?.let { return it }

        var success = false
        return try {
            block().also { success = it.isSuccess }
        } finally {
            mutex.withLock {
                activeKeys -= key
                if (success) {
                    recentSuccessAt[key] = clock()
                    trimRecentSubmissions(clock())
                    while (recentSuccessAt.size > maxRecentKeys) {
                        val oldestKey = recentSuccessAt.entries.firstOrNull()?.key ?: break
                        recentSuccessAt.remove(oldestKey)
                    }
                }
            }
        }
    }

    fun isActive(key: String): Boolean = synchronized(activeKeys) { key in activeKeys }

    private fun trimRecentSubmissions(now: Long) {
        val expired = recentSuccessAt
            .filterValues { now - it >= duplicateWindowMs }
            .keys
            .toList()
        expired.forEach { recentSuccessAt.remove(it) }
    }
}

/**
 * Protocol fallback policy (single owner of "may we resend this document through
 * another transport?"). Only PROVABLY pre-send failures qualify:
 *  - [java.net.ConnectException]: TCP connection refused — nothing was written.
 *  - [java.net.UnknownHostException]: hostname never resolved — nothing was written.
 *  - [java.net.NoRouteToHostException]: no route — nothing was written.
 *
 * A [java.net.SocketTimeoutException] is NOT a fallback candidate: the timeout may
 * have happened after the body was flushed, so resending the whole document through
 * another protocol could print it twice. The submission honestly fails instead.
 * Uncertain IPP/LPD outcomes are surfaced as [PrintOutcomeUncertainException]
 * (also never a fallback candidate) and cancel signals
 * ([PrintJobCanceledSignal]) abort the whole submission.
 */
object TransportFallbackPolicy {
    /** RAW 9100 and LPD 515 are plain TCP with no TLS. IPP may be https, so it is not listed. */
    fun isPlaintextTransport(protocol: PrinterProtocol): Boolean =
        protocol == PrinterProtocol.RAW || protocol == PrinterProtocol.LPD

    /**
     * The fallback rule. A job that failed on an encrypted transport is never resent through
     * a plaintext one, whatever the error was: the user chose, or the printer was reached
     * over, a channel that protects the document, and falling to 9100/515 would drop that
     * protection without anyone being asked. This is checked BEFORE the error type, so it
     * holds even if a future change wraps an IPP failure as a ConnectException.
     * [next] is the next protocol in the sequence, or null when there is none.
     */
    fun mayFallback(failedWasEncrypted: Boolean, next: PrinterProtocol?, error: Throwable): Boolean {
        if (next == null) return false
        if (failedWasEncrypted && isPlaintextTransport(next)) return false
        return mayFallbackAfter(error)
    }

    fun mayFallbackAfter(error: Throwable): Boolean {
        var current = error
        while (current.cause != null && current.cause !== current) {
            current = current.cause!!
        }
        return current is java.net.ConnectException ||
            current is java.net.UnknownHostException ||
            current is java.net.NoRouteToHostException
    }
}
