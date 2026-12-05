package com.mtolba.printerhubpro.data

/**
 * Spec 47.2 / 47.3 / 47.5: the budget numbers as constants, and the rule that turns a measurement into a report row.
 * Nothing here measures anything. A target with no measured value, or no device and date to name it, is NOT_MEASURED,
 * never PASS. Written, not compiled, not run.
 *
 * Source sentences (organized spec, section 47):
 *  - 47.2 discovery within 5 s on a /24, app open within 2 s, first preview page within 1 s for a 50-page file,
 *    memory under 300 MB, package under 40 MB per ABI.
 *  - 47.3 discovery success 95% or more, model identification accuracy 90% or more, measured on a declared device set.
 * "Within" is inclusive (<=); "under" is strict (<); "or more" is inclusive (>=).
 * The spec writes "MB" without saying MB or MiB. The repo's earlier APK check used 40 MiB and memory is read from
 * dumpsys in kB / 1024, so both are taken as MiB here. That reading is an assumption of this file, not the spec's.
 */
object PerformanceBudget {
    const val DISCOVERY_MAX_MS = 5_000L
    const val APP_OPEN_MAX_MS = 2_000L
    const val FIRST_PREVIEW_PAGE_MAX_MS = 1_000L
    const val PREVIEW_FIXTURE_PAGES = 50
    const val MEMORY_UNDER_MIB = 300
    const val PACKAGE_UNDER_MIB_PER_ABI = 40
    const val DISCOVERY_SUCCESS_MIN_PERCENT = 95.0
    const val MODEL_IDENTIFICATION_MIN_PERCENT = 90.0

    enum class Target(val label: String, val unit: String) {
        DISCOVERY("Discovery <= 5 s on a /24", "ms"),
        APP_OPEN("App open <= 2 s", "ms"),
        FIRST_PREVIEW_PAGE("First preview page <= 1 s (50-page file)", "ms"),
        MEMORY("Memory < 300 MB", "MiB"),
        PACKAGE_PER_ABI("Package < 40 MB per ABI", "MiB"),
        DISCOVERY_SUCCESS("Discovery success >= 95%", "%"),
        MODEL_IDENTIFICATION("Model identification >= 90%", "%");

        fun passes(value: Double): Boolean = when (this) {
            DISCOVERY -> value <= DISCOVERY_MAX_MS
            APP_OPEN -> value <= APP_OPEN_MAX_MS
            FIRST_PREVIEW_PAGE -> value <= FIRST_PREVIEW_PAGE_MAX_MS
            MEMORY -> value < MEMORY_UNDER_MIB
            PACKAGE_PER_ABI -> value < PACKAGE_UNDER_MIB_PER_ABI
            DISCOVERY_SUCCESS -> value >= DISCOVERY_SUCCESS_MIN_PERCENT
            MODEL_IDENTIFICATION -> value >= MODEL_IDENTIFICATION_MIN_PERCENT
        }

        /** 47.3 targets are ratios over a declared device set. */
        val isRatio: Boolean get() = this == DISCOVERY_SUCCESS || this == MODEL_IDENTIFICATION
    }

    enum class Verdict { PASS, FAIL, NOT_MEASURED }

    /**
     * One 47.5 row. [value] is null when nothing was measured. A ratio row also needs [deviceSet] (the declared set)
     * and [runs] > 0; a plain row needs a device model, an Android version and a date.
     */
    data class Measurement(
        val target: Target,
        val deviceModel: String? = null,
        val androidVersion: String? = null,
        val date: String? = null,
        val value: Double? = null,
        val deviceSet: String? = null,
        val runs: Int? = null
    )

    fun verdict(m: Measurement): Verdict {
        val v = m.value ?: return Verdict.NOT_MEASURED
        if (v.isNaN() || v < 0.0) return Verdict.NOT_MEASURED
        if (m.deviceModel.isNullOrBlank() || m.androidVersion.isNullOrBlank() || m.date.isNullOrBlank()) return Verdict.NOT_MEASURED
        if (m.target.isRatio) {
            if (m.deviceSet.isNullOrBlank() || (m.runs ?: 0) <= 0 || v > 100.0) return Verdict.NOT_MEASURED
        }
        return if (m.target.passes(v)) Verdict.PASS else Verdict.FAIL
    }

    /** A ratio from counts; null when there were no runs (not 0%, not 100%). */
    fun percent(successes: Int, runs: Int): Double? =
        if (runs <= 0 || successes < 0 || successes > runs) null else successes * 100.0 / runs

    /** The 47.5 row: target, device model, Android version, date, measured value, pass/fail; "-" where unknown. */
    fun reportRow(m: Measurement): List<String> {
        val verdict = verdict(m)
        val measured = m.value?.takeIf { verdict != Verdict.NOT_MEASURED }
        return listOf(
            m.target.label,
            m.deviceModel?.takeIf { it.isNotBlank() } ?: "-",
            m.androidVersion?.takeIf { it.isNotBlank() } ?: "-",
            m.date?.takeIf { it.isNotBlank() } ?: "-",
            measured?.let { "${trim(it)} ${m.target.unit}" } ?: "not measured",
            when (verdict) { Verdict.PASS -> "pass"; Verdict.FAIL -> "fail"; Verdict.NOT_MEASURED -> "-" }
        )
    }

    private fun trim(d: Double): String = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()
}
