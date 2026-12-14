package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The printer card's remediation steps, each with the condition it is about.
 *
 * Two things this has to keep true, and both are the failure modes of a keyed-locale scheme: every step
 * has a key (a step with no key is a sentence Dart cannot word), and every key has a sentence (a key with
 * no sentence renders an empty row when Dart has no wording for it either).
 */
class DiagnosticsSuggestedStepsTest {

    private fun steps(
        port: Int = 631,
        capability: String = "REPORTED",
        toner: String = "OK",
        paper: String = "OK"
    ) = DiagnosticsSuggestedSteps.forPrinter(port, capability, toner, paper)

    @Test
    fun aHealthyPrinterGetsTheOneStepThatSaysNothingIsNeeded() {
        val steps = steps()
        assertEquals(1, steps.size)
        assertEquals(DiagnosticsSuggestedSteps.NO_REMEDIATION_NEEDED, steps.single().key)
        assertTrue("the no-remediation step still says something", steps.single().sentence.isNotBlank())
    }

    @Test
    fun everyConditionThatHoldsAddsItsOwnKeyAndItsOwnSentence() {
        val steps = steps(port = 0, capability = "UNKNOWN", toner = "Low", paper = "Empty")
        assertEquals(
            listOf(
                DiagnosticsSuggestedSteps.NO_RESOLVED_ENDPOINT_PORT,
                DiagnosticsSuggestedSteps.CAPABILITIES_UNCONFIRMED,
                DiagnosticsSuggestedSteps.CONSUMABLES_LOW
            ),
            steps.map { it.key }
        )
        assertTrue(
            "no-remediation must not be said beside three real steps",
            steps.none { it.key == DiagnosticsSuggestedSteps.NO_REMEDIATION_NEEDED }
        )
        for (step in steps) {
            assertTrue("${step.key} has no sentence", step.sentence.isNotBlank())
        }
    }

    @Test
    fun paperLowAloneIsEnoughToAskForConsumables() {
        val steps = steps(paper = "Low")
        assertEquals(listOf(DiagnosticsSuggestedSteps.CONSUMABLES_LOW), steps.map { it.key })
    }

    @Test
    fun everyStepHasAKeyAndEveryKeyHasAStep() {
        // The two lists the payload sends are built from this one, so this is the assertion that keeps
        // them the same length: one key per sentence, in the same order, never one without the other.
        for (branch in listOf(
            steps(),
            steps(port = 0),
            steps(capability = "NOT_REPORTED"),
            steps(toner = "low"),
            steps(port = 0, capability = "UNKNOWN", toner = "Low", paper = "Empty")
        )) {
            assertEquals(branch.size, branch.map { it.key }.distinct().size)
            assertEquals(branch.size, branch.count { it.sentence.isNotBlank() })
        }
    }
}
