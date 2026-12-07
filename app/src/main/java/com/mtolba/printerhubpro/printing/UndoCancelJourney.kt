package com.mtolba.printerhubpro.printing

/**
 * 50.13: the journey line a cancel inside the undo window writes.
 *
 * The cancel arrives as a lambda inside the activity's hold setup, which no unit test can reach, so the
 * line is written through this one function instead of inline. What it records is a fact about the flow
 * and not a preference: the hold's timer had not fired, the send lives inside the dispatch lambda the
 * timer would have reached, so nothing was submitted and no bytes reached the printer.
 *
 * The correlation id is the request trace id the submit was held under, not a new one. PrintSubmitRequest
 * records METHOD_CHANNEL under that same id and the plan carries it, so the cancel line lands in the same
 * journey as the submit it cancelled - which is the only way a reader can see the two together. A
 * malformed id writes no line at all rather than one under an invented id: [PrintJourney.record] refuses
 * it, and an invented id would join the cancel to a journey that does not exist.
 */
object UndoCancelJourney {

    /** The outcome word a reader greps for. Stable, because a bug report quotes it. */
    const val OUTCOME = "cancelled_in_undo_window"

    /** The detail, built here so the wording cannot drift between the activity and a test. */
    fun detail(holdId: String): String = "hold=$holdId; nothing submitted, no bytes reached the printer"

    /** Writes the line, or nothing when [requestId] is not a usable id. Returns the line as written. */
    fun record(requestId: String?, printerId: String?, holdId: String): String? =
        PrintJourney.record(
            correlationId = requestId,
            step = JourneyLog.Step.UI_RESPONSE,
            outcome = OUTCOME,
            printerId = printerId,
            detail = detail(holdId)
        )
}
