package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 7f: the decision a submission links to. The rule is update-only, so the cases that matter are the ones
 * where it must pick nothing.
 */
class DecisionStampTest {

    private fun candidate(
        id: String,
        printerId: String = "p1",
        submissionKey: String? = null,
        createdAt: Long
    ) = DecisionStamp.Candidate(id, printerId, submissionKey, createdAt)

    @Test
    fun picksTheNewestUnsubmittedDecisionForThePrinter() {
        val chosen = DecisionStamp.choose(
            listOf(
                candidate("old", createdAt = 100),
                candidate("new", createdAt = 300),
                candidate("middle", createdAt = 200)
            ),
            submissionKey = "p1|abc",
            printerId = "p1"
        )
        assertEquals("new", chosen)
    }

    @Test
    fun ignoresDecisionsAlreadyLinkedToASubmission() {
        val chosen = DecisionStamp.choose(
            listOf(
                candidate("linked", submissionKey = "p1|earlier", createdAt = 500),
                candidate("open", createdAt = 400)
            ),
            submissionKey = "p1|abc",
            printerId = "p1"
        )
        assertEquals("open", chosen)
    }

    @Test
    fun prefersTheRowThatAlreadyCarriesThisExactKey() {
        val chosen = DecisionStamp.choose(
            listOf(
                candidate("same-key", submissionKey = "p1|abc", createdAt = 100),
                candidate("open-newer", createdAt = 900)
            ),
            submissionKey = "p1|abc",
            printerId = "p1"
        )
        assertEquals("same-key", chosen)
    }

    @Test
    fun neverTakesAnotherPrintersDecision() {
        val chosen = DecisionStamp.choose(
            listOf(candidate("other", printerId = "p2", createdAt = 900)),
            submissionKey = "p1|abc",
            printerId = "p1"
        )
        assertNull(chosen)
    }

    @Test
    fun nothingRecordedMeansNoStampAndThePrintStillGoesAhead() {
        assertNull(DecisionStamp.choose(emptyList(), submissionKey = "p1|abc", printerId = "p1"))
    }

    @Test
    fun everyDecisionAlreadyLinkedMeansNoStamp() {
        val chosen = DecisionStamp.choose(
            listOf(
                candidate("a", submissionKey = "p1|x", createdAt = 100),
                candidate("b", submissionKey = "p1|y", createdAt = 200)
            ),
            submissionKey = "p1|abc",
            printerId = "p1"
        )
        assertNull(chosen)
    }

    @Test
    fun blankKeyOrPrinterNeverStamps() {
        assertNull(DecisionStamp.choose(listOf(candidate("a", createdAt = 1)), submissionKey = "", printerId = "p1"))
        assertNull(DecisionStamp.choose(listOf(candidate("a", createdAt = 1)), submissionKey = "p1|abc", printerId = ""))
    }
}
