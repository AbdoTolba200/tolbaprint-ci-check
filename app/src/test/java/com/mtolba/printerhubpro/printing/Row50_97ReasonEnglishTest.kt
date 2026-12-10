package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.97: the decision surface carries both languages.
 *
 * The point of these is that the English is written where the rule is, so a reason that reaches the
 * panel arrives able to say itself in the screen's language instead of leaving the panel to translate
 * a code it may not know. A reason with no English is allowed - the panel falls back to the Arabic
 * rather than showing a blank line - but a reason the engine writes itself is not allowed to be one.
 *
 * Reach: this walks the decisions the engine actually builds, so deleting the English from any
 * construction in the files this touches makes one of these fail.
 */
class Row50_97ReasonEnglishTest {

    private fun snapshot(
        printerId: String = "p1",
        supportsColor: Boolean? = true,
        supportsDuplex: Boolean? = true,
        trust: CapabilityTrust? = null
    ) = PrinterSnapshot(
        printerId = printerId,
        displayName = "Printer $printerId",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 50)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        supportsColor = supportsColor,
        supportsDuplex = supportsDuplex,
        queuedJobs = 0,
        isDefault = false,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5,
        expectedRemainingMs = null,
        capabilityTrust = trust
    )

    private val staleTrust = CapabilityTrust(
        source = CapabilitySource.STORED_SNAPSHOT,
        protocol = "IPP",
        freshness = CapabilityFreshness.STALE,
        ageMs = 9_000_000L,
        confidence = AttributeConfidence.INFERRED,
        liveConfirmed = false,
        note = "قيم محفوظة بلا مصدر.",
        noteEn = "Values stored with no source."
    )

    private fun everyReason(decision: PrintDecision): List<Reason> = buildList {
        addAll(decision.warnings)
        decision.eligible.forEach { addAll(it.reasons) }
        decision.rejected.forEach { addAll(it.blockers) }
        decision.tray.reasons.let { addAll(it) }
        decision.tray.warning?.let { add(it) }
    }

    @Test
    fun `a reason the engine writes says itself in both languages`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 1),
            emptyList(),
            DecisionPolicy()
        )
        assertTrue("the no-printer decision should carry a warning", decision.warnings.isNotEmpty())
        for (reason in everyReason(decision)) {
            assertTrue("${reason.code} has no English", reason.textEn.isNotBlank())
            assertNotEquals("${reason.code} carries the Arabic twice", reason.textAr, reason.textEn)
        }
    }

    @Test
    fun `a blocker says itself in both languages`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 10, wantsDuplex = true),
            listOf(snapshot(supportsDuplex = false)),
            DecisionPolicy()
        )
        val blockers = decision.rejected.flatMap { it.blockers }
        assertTrue("the printer should have been ruled out", blockers.isNotEmpty())
        for (blocker in blockers) {
            assertTrue("${blocker.code} has no English", blocker.textEn.isNotBlank())
        }
    }

    @Test
    fun `a trust note reaches the panel in both languages`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 10),
            listOf(snapshot(trust = staleTrust)),
            DecisionPolicy()
        )
        val note = decision.warnings.firstOrNull { it.code == "CAPABILITY_NOT_LIVE_CONFIRMED" }
        assertTrue("the unconfirmed-capability warning should be there", note != null)
        assertEquals("Values stored with no source.", note!!.textEn)
    }

    @Test
    fun `a reason built without English reports none, which is not the same as saying nothing`() {
        val bare = Reason("SOME_CODE", "جملة عربية.", null)
        assertTrue(bare.textEn.isEmpty())
        assertTrue(bare.textAr.isNotBlank())
    }
}
