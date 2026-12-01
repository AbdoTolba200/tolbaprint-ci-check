package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 7f: the decision a submission links to. The rule is update-only, so the cases that matter are the ones
 * where it must pick nothing.
 *
 * 7f9: the recency fallback is a guess, and a guess is only allowed inside [DecisionStamp.MAX_GUESS_AGE_MS].
 * The tests below fix both sides of that boundary and the fact that the cap never applies to a row that
 * already carries the submission's own key.
 */
class DecisionStampTest {

    private val now = 1_000L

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
            printerId = "p1",
            nowMs = now
        )
        assertEquals("new", chosen?.id)
        assertTrue("the recency fallback is a guess", chosen?.guessed == true)
    }

    @Test
    fun ignoresDecisionsAlreadyLinkedToASubmission() {
        val chosen = DecisionStamp.choose(
            listOf(
                candidate("linked", submissionKey = "p1|earlier", createdAt = 500),
                candidate("open", createdAt = 400)
            ),
            submissionKey = "p1|abc",
            printerId = "p1",
            nowMs = now
        )
        assertEquals("open", chosen?.id)
    }

    @Test
    fun prefersTheRowThatAlreadyCarriesThisExactKey() {
        val chosen = DecisionStamp.choose(
            listOf(
                candidate("same-key", submissionKey = "p1|abc", createdAt = 100),
                candidate("open-newer", createdAt = 900)
            ),
            submissionKey = "p1|abc",
            printerId = "p1",
            nowMs = now
        )
        assertEquals("same-key", chosen?.id)
        assertFalse("a row that already carries this key is not a guess", chosen?.guessed == true)
    }

    @Test
    fun neverTakesAnotherPrintersDecision() {
        val chosen = DecisionStamp.choose(
            listOf(candidate("other", printerId = "p2", createdAt = 900)),
            submissionKey = "p1|abc",
            printerId = "p1",
            nowMs = now
        )
        assertNull(chosen)
    }

    @Test
    fun nothingRecordedMeansNoStampAndThePrintStillGoesAhead() {
        assertNull(DecisionStamp.choose(emptyList(), submissionKey = "p1|abc", printerId = "p1", nowMs = now))
    }

    @Test
    fun everyDecisionAlreadyLinkedMeansNoStamp() {
        val chosen = DecisionStamp.choose(
            listOf(
                candidate("a", submissionKey = "p1|x", createdAt = 100),
                candidate("b", submissionKey = "p1|y", createdAt = 200)
            ),
            submissionKey = "p1|abc",
            printerId = "p1",
            nowMs = now
        )
        assertNull(chosen)
    }

    @Test
    fun blankKeyOrPrinterNeverStamps() {
        assertNull(DecisionStamp.choose(listOf(candidate("a", createdAt = 1)), submissionKey = "", printerId = "p1", nowMs = now))
        assertNull(DecisionStamp.choose(listOf(candidate("a", createdAt = 1)), submissionKey = "p1|abc", printerId = "", nowMs = now))
    }

    @Test
    fun anOldDecisionIsNeverGuessedIntoANewSubmission() {
        val tenMinutes = DecisionStamp.MAX_GUESS_AGE_MS
        val chosen = DecisionStamp.choose(
            listOf(candidate("stale", createdAt = now - tenMinutes - 1)),
            submissionKey = "p1|abc",
            printerId = "p1",
            nowMs = now
        )
        assertNull("a decision older than the cap must not be linked by guessing", chosen)
    }

    @Test
    fun aDecisionJustInsideTheCapIsStillGuessed() {
        val tenMinutes = DecisionStamp.MAX_GUESS_AGE_MS
        val chosen = DecisionStamp.choose(
            listOf(candidate("fresh", createdAt = now - tenMinutes + 1)),
            submissionKey = "p1|abc",
            printerId = "p1",
            nowMs = now
        )
        assertEquals("fresh", chosen?.id)
        assertTrue(chosen?.guessed == true)
    }

    @Test
    fun theAgeCapNeverAppliesToTheRowsOwnKey() {
        val tenMinutes = DecisionStamp.MAX_GUESS_AGE_MS
        val chosen = DecisionStamp.choose(
            listOf(candidate("hours-old", submissionKey = "p1|abc", createdAt = now - 10 * tenMinutes)),
            submissionKey = "p1|abc",
            printerId = "p1",
            nowMs = now
        )
        assertEquals("hours-old", chosen?.id)
        assertFalse(chosen?.guessed == true)
    }

    @Test
    fun aDecisionExactlyAtTheCapIsStillEligible() {
        val tenMinutes = DecisionStamp.MAX_GUESS_AGE_MS
        val chosen = DecisionStamp.choose(
            listOf(candidate("boundary", createdAt = now - tenMinutes)),
            submissionKey = "p1|abc",
            printerId = "p1",
            nowMs = now
        )
        assertEquals("the cap is inclusive", "boundary", chosen?.id)
    }
}
