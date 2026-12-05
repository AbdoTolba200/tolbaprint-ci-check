package com.mtolba.printerhubpro.faults.flow

import com.mtolba.printerhubpro.faults.web.WebFixResult
import com.mtolba.printerhubpro.faults.web.WebFixStatus

/**
 * The join between stage 1 and stage 3: turns what the vendor-documentation lookup returned into the one fix the flow
 * can offer, or into nothing.
 *
 * It is a separate file so the flow itself carries no dependency on the parser package: [FaultEscalation] and
 * [FaultFix] are plain Kotlin, and this is the only place that knows both sides.
 *
 * Nothing is invented here. A result that is not [WebFixStatus.FOUND] yields null, which the caller reports as
 * [com.mtolba.printerhubpro.faults.flow.FaultEscalationEvent.WebLookupFinished] with `found = 0`; that is a real
 * answer and it leads to the hand-off, not to a made-up step.
 */
object WebFixAdapter {

    /**
     * One fix, built from the steps the page gave. The source is [FaultFixSource.WEB], the animation key is null by
     * construction, and the page URL comes from the steps themselves, so the label and the link describe the same
     * page the words came from.
     */
    fun toFix(result: WebFixResult): FaultFix? {
        if (result.status != WebFixStatus.FOUND) return null
        val steps = result.steps
        if (steps.isEmpty()) return null
        val url = steps.firstOrNull { it.sourceUrl.isNotBlank() }?.sourceUrl ?: return null
        return FaultFix(
            id = url,
            source = FaultFixSource.WEB,
            lines = steps.map { FaultFixLine(it.text, it.kind) },
            animationKey = null,
            sourceUrl = url
        )
    }

    /**
     * The count the flow needs. Kept as its own function because the flow takes a number, not a fix: the caller holds
     * the fixes, and the machine only needs to know how many there are.
     */
    fun foundCount(result: WebFixResult): Int = if (toFix(result) != null) 1 else 0
}
