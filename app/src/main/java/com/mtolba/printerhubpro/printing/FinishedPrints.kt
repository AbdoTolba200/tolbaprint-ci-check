package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.model.PrintJob

/**
 * The finished prints the 50.x features seed from: jobs the PRINTER itself confirmed as completed.
 *
 * A job counts only when all three hold: its state is COMPLETED (or SUCCESS), its status source is PRINTER, and
 * its truthfulEstimate flag is false. Transport acceptance, inference from the printer no longer listing the job,
 * time estimates, and a printer-accepted-only state do not count. confirmedPages is not required: null there is
 * "unconfirmed", which does not make a confirmed completion unconfirmed.
 *
 * Every settings field is "settings SENT" for that job, not what the printer used, and null stays null
 * (blank text is "not recorded" and becomes null). No default is filled in.
 * Derived from the job rows already stored; there is no second store, so it cannot disagree with the history.
 */
object FinishedPrints {
    fun isConfirmedFinished(job: PrintJob): Boolean =
        JobStateModel.read(job).phase == JobPhase.COMPLETED &&
            job.statusSource.trim().equals(JobTrackingEngine.SOURCE_PRINTER, ignoreCase = true) &&
            !job.truthfulEstimate

    private fun finishedAt(job: PrintJob): Long = if (job.completedAt > 0L) job.completedAt else job.createdAt

    /** Newest first. [printerId] and [fileType] narrow the list when given (fileType compares ignoring case). */
    fun list(jobs: List<PrintJob>, printerId: String? = null, fileType: String? = null, limit: Int = 20): List<PrintJob> =
        jobs.asSequence()
            .filter(::isConfirmedFinished)
            .filter { printerId == null || it.printerId == printerId }
            .filter { fileType == null || it.fileType.trim().equals(fileType.trim(), ignoreCase = true) }
            .sortedWith(compareByDescending<PrintJob> { finishedAt(it) }.thenByDescending { it.createdAt })
            .take(limit.coerceIn(1, 200))
            .toList()

    /** The newest confirmed print of this file type on this printer, or null. Not "the last settings used". */
    fun lastSuccessful(jobs: List<PrintJob>, printerId: String, fileType: String): PrintJob? =
        list(jobs, printerId, fileType, limit = 1).firstOrNull()

    private fun text(v: String?): String? = v?.trim()?.takeIf { it.isNotEmpty() }

    /** The settings that were sent. Keys are always present; a value that was not recorded is null. */
    fun settingsOf(job: PrintJob): Map<String, Any?> = mapOf(
        "copies" to job.copies,
        "pageRange" to text(job.pageRange),
        "paperSize" to text(job.paperSize),
        "colorMode" to text(job.colorMode),
        "duplex" to job.duplex,
        "orientation" to text(job.orientation),
        "quality" to text(job.quality),
        "margins" to text(job.margins),
        "paperSource" to text(job.paperSource),
        "mediaType" to text(job.mediaType),
        "presetName" to text(job.presetName)
    )

    fun toMap(job: PrintJob): Map<String, Any?> = mapOf(
        "jobId" to job.id,
        "documentName" to text(job.documentName),
        "printerId" to job.printerId,
        "printerName" to text(job.printerName),
        "fileType" to text(job.fileType),
        "completedAt" to job.completedAt.takeIf { it > 0L },
        "confirmedPages" to job.confirmedPages,
        "settingsSent" to settingsOf(job)
    )
}
