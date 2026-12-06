package com.mtolba.printerhubpro.faults.flow

import com.mtolba.printerhubpro.faults.text.FaultDbRecord
import com.mtolba.printerhubpro.faults.text.FaultDbLookup
import com.mtolba.printerhubpro.faults.text.FaultKeyKind
import com.mtolba.printerhubpro.faults.web.FaultQuery
import com.mtolba.printerhubpro.faults.web.MatchKind
import com.mtolba.printerhubpro.faults.web.StepKind
import com.mtolba.printerhubpro.faults.web.WebFixResult
import com.mtolba.printerhubpro.faults.web.WebFixStatus

/**
 * What to offer after the user says a fix did not work. The one place that decides it, on this side of
 * the bridge, so the panel never has to infer a state of its own.
 *
 * The order is fixed, and each step is a fact rather than a preference:
 *  1. If the maker's table has a fix the user has not tried, that is the answer. The web is not asked.
 *  2. If it does not, and the phone is offline, the answer is "offline". Nothing is fetched, and the
 *     panel says so instead of drawing an empty card. Offline is the phone's connection, never the
 *     printer's own reachability: those are different facts and the panel must not confuse them.
 *  3. If it does not and the phone is online, the web is asked once. A web answer is marked `web` and
 *     carries only the steps a person can act on; a note on the page stays a note.
 *  4. If the user then says the web fix did not work (its key, [WEB_PREFIX] + the record ref, is in `tried`),
 *     the answer is `exhausted`: nothing is fetched again and the panel hands off to the maker's support.
 *     Without this step the same web fix is offered again on every press and the flow never ends.
 *
 * It never throws and never invents: an answer it cannot build is `no_fix` or `unsupported`, both of
 * which the panel shows as "no fix found" beside the support hand-off.
 */
class FaultNextFix(
    private val records: List<FaultDbRecord>,
    private val online: () -> Boolean,
    private val web: suspend (FaultQuery) -> WebFixResult?,
) {

    suspend fun next(family: String?, faultText: String, tried: List<String>): Map<String, Any?> {
        val triedRefs = tried.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val answer = FaultDbLookup.resolve(family, faultText, records)
            ?: return reply(status = UNSUPPORTED, moreLocalFixes = false)
        val record = answer.record

        if (answer.recordRef !in triedRefs) {
            return reply(
                status = FOUND,
                source = SOURCE_DB,
                fixKey = answer.recordRef,
                meaningEn = record.meaningEn,
                meaningAr = record.meaningAr,
                stepsEn = record.stepsEn,
                stepsAr = record.stepsAr,
                moreLocalFixes = true,
            )
        }

        // The record's first fix was offered and did not work. The maker's table carries its fixes as an
        // ordered list, so each press offers the next one in order, and the web is asked only when the
        // list runs out. Step 1 is the record itself, so the key the panel already holds stays valid.
        val stepsCount = maxOf(record.stepsEn.size, record.stepsAr.size)
        val nextStep = (1..stepsCount).count { stepKey(answer.recordRef, it) in triedRefs } + 1
        if (nextStep <= stepsCount) {
            return reply(
                status = FOUND,
                source = SOURCE_DB,
                fixKey = stepKey(answer.recordRef, nextStep),
                meaningEn = record.meaningEn,
                meaningAr = record.meaningAr,
                stepsEn = listOfNotNull(record.stepsEn.getOrNull(nextStep - 1)),
                stepsAr = listOfNotNull(record.stepsAr.getOrNull(nextStep - 1)),
                moreLocalFixes = nextStep < stepsCount,
            )
        }

        // The web fix for this record was offered and the user said it did not work. This is checked before
        // the connection on purpose: being offline now does not change that every fix has been tried.
        if (WEB_PREFIX + answer.recordRef in triedRefs) return reply(status = EXHAUSTED, moreLocalFixes = false)

        if (!online()) return reply(status = OFFLINE, moreLocalFixes = false)

        val query = queryOf(answer.record)
        val result = try {
            web(query)
        } catch (t: Throwable) {
            null
        } ?: return reply(status = NO_FIX, moreLocalFixes = false)

        return when (result.status) {
            WebFixStatus.FOUND -> {
                val actionable = result.steps
                    .filter { it.kind == StepKind.INSTRUCTION }
                    .map { it.text.trim() }
                    .filter { it.isNotEmpty() }
                if (actionable.isEmpty()) {
                    reply(status = NO_FIX, moreLocalFixes = false)
                } else {
                    reply(
                        status = FOUND,
                        source = SOURCE_WEB,
                        fixKey = WEB_PREFIX + answer.recordRef,
                        meaningEn = result.detail.orEmpty(),
                        meaningAr = result.detail.orEmpty(),
                        stepsEn = actionable,
                        stepsAr = actionable,
                        moreLocalFixes = false,
                    )
                }
            }
            WebFixStatus.DOC_FOUND_CODE_ABSENT,
            WebFixStatus.DOC_FOUND_NO_STEPS,
            WebFixStatus.DOC_UNREACHABLE -> reply(status = NO_FIX, moreLocalFixes = false)

            WebFixStatus.VENDOR_UNSUPPORTED -> reply(status = UNSUPPORTED, moreLocalFixes = false)
        }
    }

    private fun queryOf(record: FaultDbRecord): FaultQuery = FaultQuery(
        vendor = record.vendor,
        modelFamily = record.family,
        matchKind = when (record.key.kind) {
            FaultKeyKind.DISPLAY_MESSAGE -> MatchKind.DISPLAY_MESSAGE
            FaultKeyKind.PRINTED_ERROR_CODE -> MatchKind.PRINTED_ERROR_CODE
            FaultKeyKind.LIGHT_PATTERN -> MatchKind.LIGHT_PATTERN
        },
        matchValue = record.key.value,
    )

    private fun reply(
        status: String,
        source: String = "",
        fixKey: String = "",
        meaningEn: String = "",
        meaningAr: String = "",
        stepsEn: List<String> = emptyList(),
        stepsAr: List<String> = emptyList(),
        moreLocalFixes: Boolean,
    ): Map<String, Any?> = linkedMapOf(
        "status" to status,
        "fixKey" to fixKey,
        "source" to source,
        "meaningEn" to meaningEn,
        "meaningAr" to meaningAr,
        "stepsEn" to stepsEn.joinToString("\n"),
        "stepsAr" to stepsAr.joinToString("\n"),
        "moreLocalFixes" to moreLocalFixes,
    )

    companion object {
        const val FOUND = "found"
        const val NO_FIX = "no_fix"
        const val OFFLINE = "offline"
        const val UNSUPPORTED = "unsupported"
        const val EXHAUSTED = "exhausted"
        const val WEB_PREFIX = "web|"
        private const val MAX_KEYS = 32
        private const val MAX_KEY_LENGTH = 256

        /**
         * The `tried` list from the channel. Fix keys are the table's own refs ("vendor|family|kind|value"),
         * which contain '|' and often spaces, so the id pattern the bridge uses for printer and job ids would
         * drop every one of them and the flow would never leave the first fix. A key is only compared for
         * equality against a ref the host computed itself, so an unrecognised one cannot select or skip
         * anything: this only has to keep real keys and drop what is not text.
         */
        fun parseTried(raw: Any?): List<String> = (raw as? List<*>).orEmpty()
            .mapNotNull { (it as? String)?.trim() }
            .filter { it.isNotEmpty() && it.length <= MAX_KEY_LENGTH && it.none { c -> c.isISOControl() } }
            .take(MAX_KEYS)
        const val SOURCE_DB = "db"
        const val SOURCE_WEB = "web"

        /** The key for one step of a record. Step 1 is the record's own reference, unchanged. */
        fun stepKey(recordRef: String, step: Int): String =
            if (step <= 1) recordRef else "$recordRef#$step"
    }
}
