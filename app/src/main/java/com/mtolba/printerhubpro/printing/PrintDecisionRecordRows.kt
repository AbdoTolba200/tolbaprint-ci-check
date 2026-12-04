package com.mtolba.printerhubpro.printing

/**
 * 36.6: what the decision record keeps for each eligible printer: id, score and the weights the
 * score was built from, in the order the engine produced them. Plain values, so the shape is
 * testable without a JSON library. Nothing is derived here: a printer that was not scored has an
 * empty weights list and the record says so with an empty array, never with made-up weights.
 * Written, not compiled, not run.
 */
object PrintDecisionRecordRows {
    data class Row(val printerId: String, val score: Double, val weights: List<ScoreWeight>)

    fun eligibleRows(eligible: List<PrinterEvaluation>): List<Row> =
        eligible.map { Row(it.printerId, it.score, it.weights) }
}
