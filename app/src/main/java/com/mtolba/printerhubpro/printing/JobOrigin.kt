package com.mtolba.printerhubpro.printing

/**
 * Where a job came from, as its row records it.
 *
 * A job can arrive through the Android print service: another app's print dialog (Word, a browser, a mail app)
 * spools the document, the user picks this app's printer there, and the job becomes a real job in this app's
 * queue. The gesture that approved it was that other app's Print button, not this app's confirm screen, and the
 * queue row says so in one line.
 *
 * The value is derived from the plan's own execution path ([of]) rather than passed by whichever caller
 * remembers to pass it, so a send path cannot forget it and a replay records the path it actually took: a job
 * retried from this app's queue is an app job, whatever the original was.
 *
 * Blank is not a third origin. A row that recorded none - every row written before v26, and the paths that do
 * not go through the canonical submit - says nothing at all, and the row draws nothing for it rather than
 * claiming the job came from this app.
 */
enum class JobOrigin(val wire: String) {
    /** Started inside this app: the print flow, a reprint, a text or favourites send. */
    APP("app"),

    /** Spooled by the Android print framework from another app's print dialog. */
    PRINT_SERVICE("print_service");

    companion object {
        /** The origin of a submission that reached the repository along [executionPath]. */
        fun of(executionPath: PrintExecutionPath): JobOrigin =
            if (executionPath == PrintExecutionPath.ANDROID_PRINT_SERVICE) PRINT_SERVICE else APP

        /** What a stored wire value names, or null when the row recorded none or a value this build does not know. */
        fun read(wire: String?): JobOrigin? {
            val trimmed = wire?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            return values().firstOrNull { it.wire == trimmed }
        }
    }
}
