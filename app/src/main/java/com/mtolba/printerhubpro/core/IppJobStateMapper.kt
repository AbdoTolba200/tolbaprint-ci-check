package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.nativecore.RustNetBridge

/**
 * Maps an RFC 8011 job-state value returned by IPP Get-Job-Attributes to a truthful
 * in-app job state. Pure and unit-testable: no clocks, no I/O.
 *
 * Every mapped state is a direct printer report (truthfulEstimate=false); progress is
 * derived from job-impressions-completed only when the printer actually reports it.
 */
object IppJobStateMapper {

    data class MappedJobState(
        val state: JobStatus,
        val progressPercent: Int,
        val truthfulEstimate: Boolean,
        val message: String,
        val terminal: Boolean
    )

    /**
     * The RFC 8011 name for a job-state value, answered by the engine
     * (native/printer_core/src/ipp.rs, job_state_name). This used to be a second copy of the
     * same seven cases; the copy here was the older of the two answers.
     */
    fun jobStateName(state: Int): String = RustNetBridge.ippJobStateName(state)

    fun map(
        ippJobState: Int,
        previousProgress: Int,
        impressionsCompleted: Int?,
        expectedImpressions: Int
    ): MappedJobState? {
        return when (ippJobState) {
            3, 4 -> MappedJobState(
                state = JobStatus.QUEUED,
                progressPercent = previousProgress.coerceIn(-1, 95),
                truthfulEstimate = false,
                message = "الطابعة أعلنت عبر IPP أن المهمة في قائمة الانتظار.",
                terminal = false
            )
            5 -> {
                val progress = progressFromImpressions(previousProgress, impressionsCompleted, expectedImpressions)
                val detail = if (impressionsCompleted != null && impressionsCompleted > 0) {
                    " (صفحات مكتملة حسب الطابعة: $impressionsCompleted)"
                } else {
                    ""
                }
                MappedJobState(
                    state = JobStatus.PRINTING,
                    progressPercent = progress,
                    truthfulEstimate = false,
                    message = "الطابعة تنفّذ المهمة الآن$detail.",
                    terminal = false
                )
            }
            6 -> MappedJobState(
                state = JobStatus.PRINTING,
                progressPercent = previousProgress,
                truthfulEstimate = false,
                message = "أوقفت الطابعة معالجة المهمة مؤقتًا — تحقق من الورق أو الحبر أو العطل الظاهر على الطابعة.",
                terminal = false
            )
            7 -> MappedJobState(
                state = JobStatus.CANCELED,
                progressPercent = -1,
                truthfulEstimate = false,
                message = "أكدت الطابعة عبر IPP أن المهمة أُلغيت.",
                terminal = true
            )
            8 -> MappedJobState(
                state = JobStatus.FAILED,
                progressPercent = -1,
                truthfulEstimate = false,
                message = "أكدت الطابعة عبر IPP أن المهمة فشلت (aborted).",
                terminal = true
            )
            9 -> MappedJobState(
                state = JobStatus.COMPLETED,
                progressPercent = 100,
                truthfulEstimate = false,
                message = "أكدت الطابعة اكتمال المهمة عبر IPP.",
                terminal = true
            )
            else -> null
        }
    }

    fun progressFromImpressions(
        previousProgress: Int,
        impressionsCompleted: Int?,
        expectedImpressions: Int
    ): Int {
        if (impressionsCompleted == null || impressionsCompleted <= 0 || expectedImpressions <= 0) {
            return previousProgress.coerceAtLeast(10).coerceAtMost(95)
        }
        val percent = ((impressionsCompleted.toDouble() / expectedImpressions.toDouble()) * 100.0).toInt()
        return percent.coerceIn(1, 99)
    }
}
