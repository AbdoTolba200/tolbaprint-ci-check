package com.mtolba.printerhubpro.printing

/**
 * Spec §35: what the app may learn from the jobs it has actually run, and what it must not pretend
 * to know.
 *
 * The engine's weights start as a guess. This adjusts them from recorded outcomes, within a bound,
 * and refuses to adjust at all below a minimum number of samples: two jobs are not evidence. Every
 * adjustment carries the sample count and the confidence it was made at, so a learned weight can
 * always be traced back to the jobs that produced it (35.7).
 *
 * It also names anomalies: a printer that keeps failing, and one error that keeps repeating. That is
 * §35.4's anomaly detection, without a model and without a claim of prediction.
 */
object PrintUsageLearning {

    /** One finished job, as it happened. */
    data class Outcome(
        val jobId: String,
        val printerId: String,
        /** True when the user picked the printer themselves rather than accepting the recommendation. */
        val chosenByUser: Boolean = false,
        val succeeded: Boolean = true,
        val durationMs: Long? = null,
        val pages: Int? = null,
        val failureCode: String? = null,
        val atMs: Long = 0L
    )

    data class Adjustment(
        val weights: DecisionWeights,
        /** Why the weights moved, in the user's terms. */
        val notes: List<String>,
        val samples: Int,
        val confidence: FactConfidence,
        /**
         * 35.7: when the newest job in the sample finished, in epoch millis. 0 means no outcome carried a
         * time, which is "not known" - [describe] then says the time is unknown instead of dating the number.
         */
        val newestSampleAtMs: Long = 0L
    )

    /**
     * 35.1: whether the user picked the printer themselves.
     *
     * Read at the wire, from what the decision the user saw recommended and the printer the job actually
     * went to: a job that went to any other printer is a job where the person chose. A decision this
     * process never showed has nothing to compare, so it counts as no override rather than as a guess.
     */
    fun wasOverride(recommendedPrinterId: String?, sentPrinterId: String): Boolean =
        recommendedPrinterId != null && recommendedPrinterId != sentPrinterId

    /** How far a learned weight may travel from the default. A queue of ten jobs must not rewrite the app. */
    const val MIN_WEIGHT = 0.5
    const val MAX_WEIGHT = 2.0

    /**
     * 35.1 / 35.2: the weights to score with next time, learned from outcomes.
     *
     * Two signals are used, both counted rather than guessed: how often the user overrode the
     * recommendation (their preference matters more than the model thought), and how often jobs
     * failed (reliability matters more). Below [minSamples] nothing moves.
     */
    fun adjust(
        base: DecisionWeights = DecisionWeights(),
        outcomes: List<Outcome>,
        minSamples: Int = 5,
        /** 35.5: the user can turn learning off. Off means the base weights, unchanged, and a note saying so. */
        enabled: Boolean = true
    ): Adjustment {
        if (!enabled) {
            return Adjustment(
                weights = base,
                notes = listOf("التعلّم من اختياراتك متوقف؛ الأوزان كما هي."),
                samples = outcomes.size,
                confidence = FactConfidence.UNKNOWN,
                newestSampleAtMs = outcomes.maxOfOrNull { it.atMs } ?: 0L
            )
        }
        if (outcomes.size < minSamples) {
            return Adjustment(
                weights = base,
                notes = listOf("لا تغيير: ${outcomes.size} مهمة فقط، وأقل من $minSamples لا يُعد دليلًا."),
                samples = outcomes.size,
                confidence = FactConfidence.UNKNOWN,
                newestSampleAtMs = outcomes.maxOfOrNull { it.atMs } ?: 0L
            )
        }
        val total = outcomes.size.toDouble()
        val overrides = outcomes.count { it.chosenByUser } / total
        val failures = outcomes.count { !it.succeeded } / total

        val preference = clamp(base.preference * (1.0 + overrides))
        val reliability = clamp(base.reliability * (1.0 + failures))

        val notes = mutableListOf<String>()
        if (overrides > 0.0) {
            notes += "غيّرت الطابعة المقترحة في ${(overrides * 100).toInt()}% من المهام؛ رفعت وزن تفضيلك."
        }
        if (failures > 0.0) {
            notes += "فشلت ${(failures * 100).toInt()}% من المهام؛ رفعت وزن الموثوقية."
        }
        if (notes.isEmpty()) {
            notes += "لا تغيير: لا تجاوزات ولا إخفاقات في هذه العينة."
        }
        notes += "العينة: ${outcomes.size} مهمة."

        return Adjustment(
            weights = base.copy(preference = preference, reliability = reliability),
            notes = notes,
            samples = outcomes.size,
            confidence = if (outcomes.size >= minSamples * 4) FactConfidence.ESTIMATED else FactConfidence.UNKNOWN,
            newestSampleAtMs = outcomes.maxOfOrNull { it.atMs } ?: 0L
        )
    }

    data class Anomaly(
        val printerId: String,
        val kind: String,
        val detail: String,
        val samples: Int
    )

    /**
     * 35.4: repeated failures on one printer, and one error that keeps coming back. Counted, not
     * inferred, and only reported once there is enough of it to be worth the user's attention.
     */
    fun anomalies(
        outcomes: List<Outcome>,
        minSamples: Int = 4,
        failureRateThreshold: Double = 0.4
    ): List<Anomaly> {
        val result = mutableListOf<Anomaly>()
        outcomes.groupBy { it.printerId }.forEach { (printerId, jobs) ->
            if (jobs.size < minSamples) return@forEach
            val failures = jobs.count { !it.succeeded }
            val rate = failures.toDouble() / jobs.size
            if (rate >= failureRateThreshold) {
                result += Anomaly(
                    printerId = printerId,
                    kind = "REPEATED_FAILURE",
                    detail = "فشلت $failures من ${jobs.size} مهمة على هذه الطابعة.",
                    samples = jobs.size
                )
            }
            jobs.mapNotNull { it.failureCode }.groupingBy { it }.eachCount()
                .filter { (_, count) -> count >= 3 }
                .forEach { (code, count) ->
                    result += Anomaly(
                        printerId = printerId,
                        kind = "REPEATED_ERROR_$code",
                        detail = "تكرر الخطأ $code عدد $count مرات.",
                        samples = jobs.size
                    )
                }
        }
        return result
    }

    /**
     * 35.7: one line that says where a learned number came from, how sure it is, and how old the sample is,
     * for the UI to show next to it.
     *
     * [nowMs] is the clock at the moment of showing. 0 means the caller has none, and the line then says the
     * time is unknown rather than inventing one. Every line whose confidence is not CONFIRMED carries the
     * estimate clause: a weight learned from the user's own jobs is an estimate, never a measured fact.
     */
    fun describe(adjustment: Adjustment, nowMs: Long = 0L): String = buildString {
        append("مبني على ${adjustment.samples} مهمة")
        append("، الثقة: ${confidenceLabel(adjustment.confidence)}")
        append("، المصدر: سجل مهامك")
        append("، ${ageText(adjustment.newestSampleAtMs, nowMs)}")
        if (adjustment.confidence != FactConfidence.CONFIRMED) {
            append(" — الرقم تقدير من استخدامك، وليس قياسًا من الطابعة.")
        }
        if (adjustment.notes.isNotEmpty()) append(" ${adjustment.notes.first()}")
    }

    /** How old the newest sample is, or that nobody knows. Never a guessed timestamp. */
    private fun ageText(newestSampleAtMs: Long, nowMs: Long): String {
        if (newestSampleAtMs <= 0L) return "وقت آخر عينة غير معروف"
        if (nowMs <= 0L) return "وقت آخر عينة غير معروف الآن"
        val minutes = ((nowMs - newestSampleAtMs).coerceAtLeast(0L)) / 60_000L
        val age = when {
            minutes < 1L -> "أقل من دقيقة"
            minutes < 120L -> "$minutes دقيقة"
            minutes < 60L * 48L -> "${minutes / 60L} ساعة"
            else -> "${minutes / (60L * 24L)} يوم"
        }
        return "آخر عينة قبل $age"
    }

    private fun confidenceLabel(confidence: FactConfidence): String = when (confidence) {
        FactConfidence.CONFIRMED -> "مؤكد"
        FactConfidence.REPORTED -> "مبلَّغ من الطابعة"
        FactConfidence.ESTIMATED -> "تقدير من الاستخدام"
        FactConfidence.UNKNOWN -> "غير كافٍ للحكم"
    }

    private fun clamp(value: Double): Double = value.coerceIn(MIN_WEIGHT, MAX_WEIGHT)
}
