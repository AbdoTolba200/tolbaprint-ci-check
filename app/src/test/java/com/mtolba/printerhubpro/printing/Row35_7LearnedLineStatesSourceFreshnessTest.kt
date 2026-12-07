package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 35.7: the line shown next to a learned weight says where the number came from, how sure it is and how
 * old its sample is, and never presents an estimate as a measured fact.
 *
 * Reach: PrintUsageLearning.adjust is what the send path asks for its weights (PrintUsageStore.weights ->
 * adjustment), and PrintUsageLearning.describe is the line the UI shows (PrintUsageStore.describe).
 *
 * What this does NOT cover: the screen itself. It proves the text the bridge hands over, not how it is laid out.
 */
class Row35_7LearnedLineStatesSourceFreshnessTest {

    private val now = 1_000_000_000_000L

    private fun outcomes(count: Int, atMs: Long) = (1..count).map {
        PrintUsageLearning.Outcome(jobId = "job-$it", printerId = "p1", chosenByUser = true, atMs = atMs)
    }

    /**
     * Mutation that must make it fail: delete the "المصدر: سجل مهامك" append, or the ageText append, in
     * PrintUsageLearning.describe.
     */
    @Test
    fun theLineNamesTheSourceTheConfidenceAndTheAgeOfTheSample() {
        val adjustment = PrintUsageLearning.adjust(outcomes = outcomes(25, atMs = now - 3L * 60L * 60L * 1000L))
        val text = PrintUsageLearning.describe(adjustment, nowMs = now)
        assertTrue(text, text.contains("25"))
        assertTrue(text, text.contains("المصدر: سجل مهامك"))
        assertTrue(text, text.contains("الثقة"))
        assertTrue(text, text.contains("آخر عينة قبل 3 ساعة"))
    }

    /**
     * A weight learned from the user's own jobs is an estimate. The line says so, in the user's terms, instead
     * of letting the number read as something the printer measured.
     * Mutation that must make it fail: drop the estimate clause, or make it conditional on CONFIRMED.
     */
    @Test
    fun anEstimateIsCalledAnEstimateNotAMeasurement() {
        val estimated = PrintUsageLearning.describe(
            PrintUsageLearning.adjust(outcomes = outcomes(25, atMs = now - 60_000L)),
            nowMs = now
        )
        assertTrue(estimated, estimated.contains("تقدير من استخدامك"))
        assertTrue(estimated, estimated.contains("وليس قياسًا من الطابعة"))

        // A sample too small to judge is still an estimate, and says the confidence it has.
        val unknown = PrintUsageLearning.describe(
            PrintUsageLearning.adjust(outcomes = outcomes(2, atMs = now - 60_000L)),
            nowMs = now
        )
        assertTrue(unknown, unknown.contains("غير كافٍ للحكم"))
        assertTrue(unknown, unknown.contains("تقدير من استخدامك"))
        assertTrue(unknown, unknown.contains("آخر عينة قبل 1 دقيقة"))
    }

    /**
     * When no outcome carried a time, or the caller has no clock, the line says the time is unknown. It never
     * dates the number with the current time.
     * Mutation that must make it fail: defaulting newestSampleAtMs to now, or printing "الآن" for a missing one.
     */
    @Test
    fun aSampleWithNoKnownTimeIsSaidToBeUnknown() {
        val untimed = PrintUsageLearning.describe(
            PrintUsageLearning.adjust(outcomes = outcomes(25, atMs = 0L)),
            nowMs = now
        )
        assertTrue(untimed, untimed.contains("وقت آخر عينة غير معروف"))
        assertFalse(untimed, untimed.contains("آخر عينة قبل"))

        val noClock = PrintUsageLearning.describe(
            PrintUsageLearning.adjust(outcomes = outcomes(25, atMs = now - 60_000L))
        )
        assertTrue(noClock, noClock.contains("وقت آخر عينة غير معروف الآن"))
        assertFalse(noClock, noClock.contains("آخر عينة قبل"))
    }
}
