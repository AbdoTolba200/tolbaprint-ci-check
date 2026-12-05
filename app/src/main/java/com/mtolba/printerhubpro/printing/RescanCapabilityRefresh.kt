package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * The capability half of a user-triggered rescan (bridge method rescanPrinter).
 *
 * A rescan is the user asking the app to look at this printer again, which makes it the right moment to ask the device
 * what it reports about itself, and the wrong moment to overwrite the capabilities a job is already relying on. So:
 * - it runs only when the user asks; nothing schedules it and nothing calls it on a timer;
 * - it runs off the main thread, inside the bridge's own IO dispatcher;
 * - it is skipped while a job for the same printer may still be using the recorded capabilities;
 * - a failed query is reported, never thrown: the rescan has already done its own work by then and must not fail
 *   because a capability query did not answer.
 *
 * The skip is the concurrency answer, and it is deliberately coarse: the recorded capabilities are what a queued or
 * printing job was planned against, so they are not replaced underneath it. The next user-triggered rescan picks up the
 * refresh once that printer has no job in flight.
 */
object RescanCapabilityRefresh {

    /** The value of [Outcome.skipped] when a job for this printer is still in flight. */
    const val SKIPPED_JOB_IN_FLIGHT = "job-in-flight"

    /** Reported when the printer is no longer saved by the time the query would run. */
    const val PRINTER_NOT_SAVED = "printer-not-saved"

    /**
     * Statuses where a job may still be relying on the capabilities recorded for its printer. UNKNOWN counts: bytes may
     * have reached the printer and nothing has proved otherwise, so a recovery decision would still read those
     * capabilities as current.
     */
    val inFlightStatuses: Set<String> = setOf(
        JobStatus.QUEUED.name,
        JobStatus.PENDING.name,
        JobStatus.SUBMITTED.name,
        JobStatus.SPOOLING.name,
        JobStatus.PRINTING.name,
        JobStatus.UNKNOWN.name
    )

    fun jobInFlight(jobs: List<PrintJob>, printerId: String): Boolean =
        jobs.any { it.printerId == printerId && it.status in inFlightStatuses }

    /** What the bridge reports for the capability part of a rescan. [skipped] is null when the refresh actually ran. */
    data class Outcome(
        val attempted: Boolean,
        val skipped: String? = null,
        val replyOk: Boolean = false,
        val firmwareVersion: String? = null,
        val error: String? = null
    ) {
        fun toBridgeMap(): Map<String, Any?> = mapOf(
            "attempted" to attempted,
            "skipped" to skipped,
            "replyOk" to replyOk,
            "firmwareVersion" to firmwareVersion,
            "error" to error
        )
    }

    /** The app's call: read the job list once, then refresh. */
    suspend fun run(repo: PrinterRepository, printerId: String): Outcome =
        run(printerId, repo.jobs.first()) { id -> CapabilityRefresh.refresh(repo, id) }

    /**
     * The same work with its inputs handed in, so the rules are testable without a database: [refresh] is called at
     * most once, never while a job is in flight, and anything it throws becomes an outcome instead of an exception.
     */
    suspend fun run(
        printerId: String,
        jobs: List<PrintJob>,
        refresh: suspend (String) -> CapabilityRefresh.Outcome?
    ): Outcome {
        if (jobInFlight(jobs, printerId)) {
            return Outcome(attempted = false, skipped = SKIPPED_JOB_IN_FLIGHT)
        }
        return try {
            val outcome = refresh(printerId)
            if (outcome == null) {
                Outcome(attempted = true, replyOk = false, error = PRINTER_NOT_SAVED)
            } else {
                Outcome(
                    attempted = true,
                    replyOk = outcome.replyOk,
                    firmwareVersion = outcome.storedFirmwareVersion,
                    error = outcome.error
                )
            }
        } catch (cancelled: CancellationException) {
            // Cancellation is the caller's decision, not a failed query: it travels.
            throw cancelled
        } catch (t: Throwable) {
            Outcome(attempted = true, replyOk = false, error = t.message ?: t::class.java.simpleName)
        }
    }
}
