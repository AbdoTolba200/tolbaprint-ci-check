package com.mtolba.printerhubpro.printing

/**
 * 33.1: the progress a queue row may show.
 *
 * Only two things count as progress: a figure the printer itself reported, and pages the host has
 * confirmed (lastConfirmedUnit over the planned total). Submitted and accepted units are not paper,
 * so they never move the number. With neither, the answer is unknown: no percentage, no estimate.
 */
data class QueueProgress(
    /** 0..100, or null when nothing real is known. */
    val percent: Int?,
    val source: Source
) {
    enum class Source {
        /** The printer reported this figure. */
        PRINTER,
        /** Confirmed units from the journal divided by the planned units. */
        HOST_CONFIRMED,
        /** Nothing real to show. */
        UNKNOWN
    }

    val known: Boolean get() = percent != null

    companion object {
        /**
         * [printerPercent] is the printer's own figure when it gave one; values outside 0..100 are
         * treated as not reported. [progress] is the job's journal progress.
         */
        fun of(printerPercent: Int?, progress: JobProgress?): QueueProgress {
            if (printerPercent != null && printerPercent in 0..100) {
                return QueueProgress(printerPercent, Source.PRINTER)
            }
            val total = progress?.totalUnits ?: 0
            if (progress != null && total > 0) {
                val confirmed = progress.lastConfirmedUnit.coerceIn(0, total)
                return QueueProgress(confirmed * 100 / total, Source.HOST_CONFIRMED)
            }
            return QueueProgress(null, Source.UNKNOWN)
        }
    }
}
