package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Spec 35.1 / 35.2 / 35.5 / 35.7: the weights the decision engine scores with are learned from the
 * jobs that actually ran, inside the 0.5-2.0 bound, and the engine really applies them.
 *
 * These tests are the guard on the wiring, not on the arithmetic: [PrintUsageLearning] already had its
 * own behaviour. What was missing was a caller - nothing recorded an outcome, nothing read the weights
 * back, and [PrinterRepository.printDecisionPolicy] started at the defaults and stayed there. The last
 * test fails if [PrintDecisionEngine] stops applying the policy's weights, which is what would make the
 * learned numbers decorative again.
 */
class Row35UsageLearningWiringTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store(max: Int = 200): Pair<PrintUsageStore, File> {
        val f = File(tmp.newFolder(), "print-usage-outcomes.tsv")
        return PrintUsageStore(f, max) to f
    }

    private fun outcome(
        id: String,
        printer: String = "p1",
        chosenByUser: Boolean = false,
        succeeded: Boolean = true,
        failureCode: String? = null,
        atMs: Long = 1000L
    ) = PrintUsageLearning.Outcome(
        jobId = id, printerId = printer, chosenByUser = chosenByUser, succeeded = succeeded,
        durationMs = 1200L, pages = 3, failureCode = failureCode, atMs = atMs
    )

    private fun snapshot() = PrinterSnapshot(
        printerId = "p1", displayName = "P1", protocol = "IPP", reachable = true,
        operationalState = "IDLE", stateReasons = emptyList(),
        trays = listOf(ReportedTray("t1", "Tray 1", "A4", "plain", 80, true, "SNMP", 5)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 80, "SNMP", 5)),
        supportedMediaSizes = listOf("A4"), supportedMediaTypes = listOf("plain"),
        supportsColor = true, supportsDuplex = true, queuedJobs = 0, isDefault = false,
        stateSource = "IPP get-printer-attributes", capabilitySource = "IPP get-printer-attributes",
        snapshotAgeSeconds = 10
    )

    @Test
    fun `an outcome written is an outcome read back`() {
        val (s, _) = store()
        s.record(outcome("k1"))
        s.record(outcome("k2", printer = "p2", chosenByUser = true, succeeded = false, failureCode = "IppSendException"))
        val back = s.outcomes()
        assertEquals(2, back.size)
        assertEquals(outcome("k1"), back[0])
        assertEquals("IppSendException", back[1].failureCode)
        assertTrue(back[1].chosenByUser)
        assertFalse(back[1].succeeded)
        assertEquals(1200L, back[0].durationMs)
        assertEquals(3, back[0].pages)
    }

    @Test
    fun `a half-written line costs one sample, not the history`() {
        val (s, f) = store()
        s.record(outcome("k1"))
        f.appendText("k2\tp1\t1\n")
        s.record(outcome("k3"))
        assertEquals(listOf("k1", "k3"), s.outcomes().map { it.jobId })
    }

    @Test
    fun `the file keeps the newest samples and does not grow without end`() {
        val (s, _) = store(max = 3)
        (1..5).forEach { s.record(outcome("k$it")) }
        assertEquals(listOf("k3", "k4", "k5"), s.outcomes().map { it.jobId })
    }

    @Test
    fun `a learned weight never leaves the 0_5 to 2_0 bound`() {
        val (s, _) = store()
        // Every job failed and every job overrode the recommendation: the strongest signal there is.
        repeat(20) { s.record(outcome("k$it", chosenByUser = true, succeeded = false)) }
        val high = PrintUsageLearning.adjust(
            base = DecisionWeights(reliability = 2.0, preference = 2.0), outcomes = s.outcomes()
        )
        assertEquals(PrintUsageLearning.MAX_WEIGHT, high.weights.reliability, 1e-9)
        assertEquals(PrintUsageLearning.MAX_WEIGHT, high.weights.preference, 1e-9)
        // Nothing to learn from: a weight already at the floor stays where it is, not below it.
        val (clean, _) = store()
        repeat(20) { clean.record(outcome("c$it")) }
        val low = PrintUsageLearning.adjust(
            base = DecisionWeights(reliability = PrintUsageLearning.MIN_WEIGHT), outcomes = clean.outcomes()
        )
        assertEquals(PrintUsageLearning.MIN_WEIGHT, low.weights.reliability, 1e-9)
    }

    @Test
    fun `learning off leaves the weights alone and says so`() {
        val (s, _) = store()
        repeat(10) { s.record(outcome("k$it", chosenByUser = true, succeeded = false)) }
        assertEquals(DecisionWeights.DEFAULT, s.weights(enabled = false))
        assertTrue(s.adjustment(enabled = false).notes.first().isNotEmpty())
    }

    @Test
    fun `an override is read at the wire, not guessed`() {
        assertTrue(PrintUsageLearning.wasOverride("p1", "p2"))
        assertFalse(PrintUsageLearning.wasOverride("p1", "p1"))
        assertFalse(PrintUsageLearning.wasOverride(null, "p1"))
    }

    @Test
    fun `the store feeds the policy and the engine really scores with those weights`() {
        val (s, _) = store()
        // Five failed jobs on an IPP printer: reliability is the weight this sample moves.
        repeat(5) { s.record(outcome("k$it", succeeded = false, failureCode = "IppSendException")) }
        val learned = s.weights()
        assertTrue("the sample must move reliability", learned.reliability > DecisionWeights.DEFAULT.reliability)

        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, colorContent = false),
            listOf(snapshot()),
            DecisionPolicy(weights = learned)
        )
        val reliability = decision.eligible.first().weights.filter { it.dimension == "reliability" }
        assertTrue("the engine must record a reliability term", reliability.isNotEmpty())
        assertEquals(learned.reliability, reliability.first().weight, 1e-9)

        // And the same job scored with the defaults comes out different: the weights are applied, not
        // merely carried. If the engine stops reading the policy's weights, this comparison collapses.
        val withDefaults = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, colorContent = false),
            listOf(snapshot()),
            DecisionPolicy()
        )
        assertTrue(
            "the learned weights must change the score",
            decision.eligible.first().score > withDefaults.eligible.first().score
        )
        assertNull(withDefaults.eligible.first().weights.firstOrNull { it.weight == learned.reliability })
    }
}
