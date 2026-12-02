package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §35: learned weights are bounded, traced to their samples, and never invented from too few jobs. */
class PrintUsageLearningTest {

    private fun outcome(
        jobId: String,
        printerId: String = "p1",
        chosenByUser: Boolean = false,
        succeeded: Boolean = true,
        failureCode: String? = null
    ) = PrintUsageLearning.Outcome(
        jobId = jobId,
        printerId = printerId,
        chosenByUser = chosenByUser,
        succeeded = succeeded,
        failureCode = failureCode
    )

    @Test
    fun `too few jobs change nothing`() {
        val adjustment = PrintUsageLearning.adjust(
            outcomes = listOf(outcome("1"), outcome("2", chosenByUser = true)),
            minSamples = 5
        )
        assertEquals(DecisionWeights(), adjustment.weights)
        assertEquals(FactConfidence.UNKNOWN, adjustment.confidence)
        assertTrue(adjustment.notes.first().contains("لا تغيير"))
    }

    @Test
    fun `overriding the recommendation raises the preference weight`() {
        val outcomes = (1..10).map { outcome("$it", chosenByUser = true) }
        val adjustment = PrintUsageLearning.adjust(outcomes = outcomes)
        assertTrue(adjustment.weights.preference > DecisionWeights().preference)
        assertEquals(10, adjustment.samples)
        assertTrue(adjustment.notes.any { it.contains("غيّرت") })
    }

    @Test
    fun `failures raise the reliability weight`() {
        val outcomes = (1..10).map { outcome("$it", succeeded = it > 4) }
        val adjustment = PrintUsageLearning.adjust(outcomes = outcomes)
        assertTrue(adjustment.weights.reliability > DecisionWeights().reliability)
    }

    @Test
    fun `a learned weight never leaves its bound`() {
        val outcomes = (1..40).map { outcome("$it", chosenByUser = true) }
        val adjustment = PrintUsageLearning.adjust(outcomes = outcomes)
        assertTrue(adjustment.weights.preference <= PrintUsageLearning.MAX_WEIGHT)
        assertTrue(adjustment.weights.preference >= PrintUsageLearning.MIN_WEIGHT)
    }

    @Test
    fun `a clean sample moves nothing`() {
        val outcomes = (1..10).map { outcome("$it") }
        val adjustment = PrintUsageLearning.adjust(outcomes = outcomes)
        assertEquals(DecisionWeights().preference, adjustment.weights.preference, 0.0001)
        assertEquals(DecisionWeights().reliability, adjustment.weights.reliability, 0.0001)
    }

    @Test
    fun `a printer that keeps failing is named as an anomaly`() {
        val outcomes = (1..6).map { outcome("$it", printerId = "bad", succeeded = false, failureCode = "jam") }
        val anomalies = PrintUsageLearning.anomalies(outcomes)
        assertTrue(anomalies.any { it.printerId == "bad" && it.kind == "REPEATED_FAILURE" })
        assertTrue(anomalies.any { it.kind == "REPEATED_ERROR_jam" })
    }

    @Test
    fun `a small sample is not an anomaly`() {
        val outcomes = (1..2).map { outcome("$it", printerId = "bad", succeeded = false) }
        assertTrue(PrintUsageLearning.anomalies(outcomes).isEmpty())
    }

    @Test
    fun `the description states the sample and the confidence`() {
        val adjustment = PrintUsageLearning.adjust(outcomes = (1..20).map { outcome("$it", chosenByUser = true) })
        val text = PrintUsageLearning.describe(adjustment)
        assertTrue(text.contains("20"))
        assertTrue(text.contains("الثقة"))
        assertFalse(text.contains("مؤكد"))
    }
}
