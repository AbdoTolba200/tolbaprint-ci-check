package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §36.6: Advanced Mode shows the plan details, the weights and the choices.
 *
 * The weights have to be the ones the score was really built from, so they are read out of the scoring
 * code itself rather than restated anywhere. Two properties are pinned here:
 *
 *  - the recorded terms add up to the score, so the payload explains the number instead of decorating it;
 *  - recording them changed nothing: the score is the same figure the engine produced before 36.6.
 */
class PrintDecisionEngineWeightsTest {

    private fun snapshot(
        printerId: String = "p1",
        queuedJobs: Int? = 0,
        expectedRemainingMs: Long? = null,
        trayLevel: Int? = 50,
        ageSeconds: Long = 5,
        protocol: String = "IPP",
        supportsColor: Boolean? = true,
        supportsDuplex: Boolean? = true,
        isDefault: Boolean = false,
        trust: CapabilityTrust? = null,
        reachable: Boolean = true
    ) = PrinterSnapshot(
        printerId = printerId,
        displayName = "Printer $printerId",
        protocol = protocol,
        reachable = reachable,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", trayLevel)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        supportsColor = supportsColor,
        supportsDuplex = supportsDuplex,
        queuedJobs = queuedJobs,
        isDefault = isDefault,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = ageSeconds,
        expectedRemainingMs = expectedRemainingMs,
        capabilityTrust = trust
    )

    private val staleTrust = CapabilityTrust(
        source = CapabilitySource.STORED_SNAPSHOT,
        protocol = "IPP",
        freshness = CapabilityFreshness.STALE,
        ageMs = 9_000_000L,
        confidence = AttributeConfidence.INFERRED,
        liveConfirmed = false,
        note = "قيم محفوظة بلا مصدر."
    )

    private fun evaluationOf(
        snapshot: PrinterSnapshot,
        policy: DecisionPolicy = DecisionPolicy(),
        needs: JobNeeds = JobNeeds(pages = 10)
    ): PrinterEvaluation {
        val decision = PrintDecisionEngine.decide(needs, listOf(snapshot), policy)
        return decision.eligible.singleOrNull() ?: decision.rejected.single()
    }

    private fun sumOfPoints(evaluation: PrinterEvaluation): Double =
        evaluation.weights.sumOf { it.points }

    private fun byDimension(evaluation: PrinterEvaluation, dimension: String) =
        evaluation.weights.filter { it.dimension == dimension }

    @Test
    fun `base plus every recorded term equals the score`() {
        val evaluation = evaluationOf(snapshot())
        assertEquals(evaluation.score, sumOfPoints(evaluation), 1e-12)
        assertEquals(1, byDimension(evaluation, "base").size)
        assertEquals(50.0, byDimension(evaluation, "base").single().points, 0.0)
    }

    @Test
    fun `the score is the same figure the engine produced before the weights were recorded`() {
        // Hand-computed with the default policy: 50 base, queue 3 jobs at weight 1.0, a 10 minute
        // printer estimate at 2.0 per 5 minutes, a tray at 40 percent (0.4 * 6.0), stale state at
        // -5.0, a stored-snapshot capability at -2.5, IPP reliability 4.0, one point each for a
        // reported colour and duplex capability, default printer 3.0, preferred printer 6.0.
        val evaluation = evaluationOf(
            snapshot(
                queuedJobs = 3,
                expectedRemainingMs = 600_000L,
                trayLevel = 40,
                ageSeconds = 300,
                trust = staleTrust,
                isDefault = true
            ),
            policy = DecisionPolicy(preferredPrinterId = "p1")
        )
        assertEquals(54.9, evaluation.score, 1e-9)
        assertEquals(54.9, sumOfPoints(evaluation), 1e-9)
    }

    @Test
    fun `the recorded weights are the policy weights that were applied`() {
        val policy = DecisionPolicy(weights = DecisionWeights.forPriority(PrintPriority.COST))
        val evaluation = evaluationOf(snapshot(trayLevel = 40), policy = policy)
        val resources = byDimension(evaluation, "resources").single()
        assertEquals(1.6, resources.weight, 0.0)
        // 0.4 * 6.0 * 1.6
        assertEquals(3.84, resources.points, 1e-9)
        // The default-priority score would be 2.4 here; the recorded weight is what makes it 3.84.
        assertEquals(50.0 - 0.0 + 3.84 + 2.0 + 4.0 + 1.0 + 1.0, evaluation.score, 1e-9)
    }

    @Test
    fun `a dimension the score did not use is not listed`() {
        val evaluation = evaluationOf(
            snapshot(supportsColor = null, supportsDuplex = null, trust = null)
        )
        val dimensions = evaluation.weights.map { it.dimension }.toSet()
        assertEquals(setOf("base", "queue", "resources", "freshness", "reliability"), dimensions)
        assertTrue(byDimension(evaluation, "capability").isEmpty())
        assertTrue(byDimension(evaluation, "preference").isEmpty())
    }

    @Test
    fun `a rejected printer carries no weights`() {
        val evaluation = evaluationOf(snapshot(reachable = false))
        assertTrue(evaluation.eligible.not())
        assertEquals(0.0, evaluation.score, 0.0)
        assertTrue(evaluation.weights.isEmpty())
    }

    @Test
    fun `every dimension named is a weight the engine really has`() {
        val policy = DecisionPolicy(
            weights = DecisionWeights(queue = 2.0, resources = 3.0, freshness = 0.5, reliability = 2.0, preference = 1.5, capability = 4.0),
            preferredPrinterId = "p1"
        )
        val evaluation = evaluationOf(
            snapshot(queuedJobs = 2, ageSeconds = 300, trust = staleTrust, isDefault = true),
            policy = policy
        )
        val expected = mapOf(
            "queue" to 2.0,
            "resources" to 3.0,
            "freshness" to 0.5,
            "reliability" to 2.0,
            "preference" to 1.5,
            "capability" to 4.0
        )
        evaluation.weights.filter { it.dimension in expected }.forEach { term ->
            assertEquals(term.dimension, expected.getValue(term.dimension), term.weight, 0.0)
        }
        // Nothing outside the six policy weights and the two flat capability nudges is ever named.
        val allowed = expected.keys + setOf("base", "capability_reported_color", "capability_reported_duplex")
        assertTrue(evaluation.weights.all { it.dimension in allowed })
        // The capability term is the provenance adjustment times the weight that was in force.
        assertEquals(-2.5 * 4.0, byDimension(evaluation, "capability").single().points, 1e-9)
        assertEquals(evaluation.score, sumOfPoints(evaluation), 1e-12)
    }
}
