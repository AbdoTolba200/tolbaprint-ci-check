package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 36.6, the record side: every eligible printer's row keeps the weights its score was built from,
 * in order, and an unscored printer keeps an empty list. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). The JSON
 * writing around these rows lives in PrinterRepository.decisionJson and is not unit tested (needs org.json at test time).
 */
class Row36_6DecisionRecordWeightsTest {
    private fun eval(id: String, score: Double, weights: List<ScoreWeight>) = PrinterEvaluation(
        printerId = id, displayName = id, eligible = true, score = score,
        blockers = emptyList(), reasons = emptyList(), weights = weights
    )

    @Test
    fun eachEligibleRowCarriesItsOwnWeightsInOrder() {
        val a = listOf(ScoreWeight("queue", 1.5, -3.0), ScoreWeight("resources", 1.0, 4.5))
        val b = listOf(ScoreWeight("freshness", 2.0, -10.0))
        val rows = PrintDecisionRecordRows.eligibleRows(listOf(eval("p1", 7.5, a), eval("p2", 2.0, b)))
        assertEquals(listOf("p1", "p2"), rows.map { it.printerId })
        assertEquals(listOf(7.5, 2.0), rows.map { it.score })
        assertEquals(a, rows[0].weights)
        assertEquals(b, rows[1].weights)
        assertEquals(listOf("queue", "resources"), rows[0].weights.map { it.dimension })
        assertEquals(listOf(1.5, 1.0), rows[0].weights.map { it.weight })
        assertEquals(listOf(-3.0, 4.5), rows[0].weights.map { it.points })
    }

    @Test
    fun aPrinterThatWasNotScoredKeepsAnEmptyListNotInventedWeights() {
        val rows = PrintDecisionRecordRows.eligibleRows(listOf(eval("p1", 0.0, emptyList())))
        assertTrue(rows.single().weights.isEmpty())
    }

    @Test
    fun noEligiblePrintersGivesNoRows() {
        assertTrue(PrintDecisionRecordRows.eligibleRows(emptyList()).isEmpty())
    }
}
