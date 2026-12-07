package com.mtolba.printerhubpro.printing

/**
 * 38.4: the busy-printer notice as the UI receives it.
 *
 * Two shapes, never one with a hole in it: either an alternative to offer (with the sentence that names both
 * printers), or the reason nothing is offered. Both are absent when the chosen printer is not busy at all, which
 * is not the same as "busy and nothing to say".
 */
object BusyNoticePayload {

    fun of(result: PrintPlanService.Result): Map<String, Any?> = mapOf(
        "ok" to true,
        "alternative" to result.busyAlternative?.let { alt ->
            mapOf(
                "printerId" to alt.printerId,
                "displayName" to alt.displayName,
                "textAr" to alt.textAr,
                "expectedWaitMs" to alt.expectedWaitMs,
                "switchAutomatically" to alt.switchAutomatically
            )
        },
        "reasonAr" to result.busyNoAlternativeReasonAr
    )
}
