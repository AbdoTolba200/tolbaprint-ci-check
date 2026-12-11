package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 29.5 and 30.5: capability provenance and freshness reach the choice, and spec 30.7: a wait
 * estimate stays an estimate. Nothing here sends a print.
 */
class CapabilityTrustDecisionTest {

    private val needs = JobNeeds(pages = 2, mediaSize = "A4")

    private fun trust(
        source: CapabilitySource,
        liveConfirmed: Boolean,
        note: String = "قدرات من ${source.label}."
    ) = CapabilityTrust(
        source = source,
        protocol = if (source == CapabilitySource.LIVE_PROTOCOL) "IPP" else "",
        freshness = if (liveConfirmed) CapabilityFreshness.FRESH else CapabilityFreshness.UNKNOWN,
        ageMs = if (liveConfirmed) 5_000L else -1L,
        confidence = if (liveConfirmed) AttributeConfidence.CONFIRMED else AttributeConfidence.INFERRED,
        liveConfirmed = liveConfirmed,
        note = note
    )

    private fun printer(
        id: String,
        capabilityTrust: CapabilityTrust? = null,
        queuedJobs: Int? = 0,
        expectedRemainingMs: Long? = null,
        color: Boolean? = true
    ) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = color,
        supportsDuplex = true,
        queuedJobs = queuedJobs,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5,
        expectedRemainingMs = expectedRemainingMs,
        capabilityTrust = capabilityTrust
    )

    @Test
    fun `a live-confirmed printer outranks one whose capabilities are only a model file`() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(
                printer("model", capabilityTrust = trust(CapabilitySource.CATALOG_MODEL, false)),
                printer("live", capabilityTrust = trust(CapabilitySource.LIVE_PROTOCOL, true))
            )
        )
        assertEquals("live", decision.chosenPrinterId)
        val modelEval = decision.eligible.first { it.printerId == "model" }
        assertTrue(
            modelEval.reasons.any { it.code == "CAPABILITY_TRUST" && it.params?.get("source") == "CATALOG_MODEL" }
        )
    }

    @Test
    fun `no trust information claims nothing and costs nothing`() {
        val without = PrintDecisionEngine.decide(needs, listOf(printer("a"))).eligible.single()
        val with = PrintDecisionEngine.decide(
            needs,
            listOf(printer("a", capabilityTrust = trust(CapabilitySource.LIVE_PROTOCOL, true)))
        ).eligible.single()
        assertTrue(with.score > without.score)
        assertFalse(without.reasons.any { it.code.startsWith("CAPABILITY_") })
        assertFalse(
            PrintDecisionEngine.decide(needs, listOf(printer("a"))).warnings
                .any { it.code == "CAPABILITY_NOT_LIVE_CONFIRMED" }
        )
    }

    @Test
    fun `a chosen printer whose capabilities came from a model file says so`() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(printer("solo", capabilityTrust = trust(CapabilitySource.CATALOG_MODEL, false, "قدرات من ملف الموديل (M404).")))
        )
        assertEquals("solo", decision.chosenPrinterId)
        val warning = decision.warnings.first { it.code == "CAPABILITY_NOT_LIVE_CONFIRMED" }
        assertTrue(warning.textAr.contains("ملف الموديل"))
        assertFalse(decision.warnings.any { it.code == "COLOR_FROM_INFERENCE" })
    }

    @Test
    fun `a colour document on inferred colour needs the user`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, colorContent = true, mediaSize = "A4"),
            listOf(printer("solo", capabilityTrust = trust(CapabilitySource.VENDOR_PROFILE, false)))
        )
        assertTrue(decision.needsUserConfirmation)
        assertTrue(decision.warnings.any { it.code == "COLOR_FROM_INFERENCE" })
    }

    @Test
    fun `a live-confirmed colour capability does not need the user`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, colorContent = true, mediaSize = "A4"),
            listOf(printer("solo", capabilityTrust = trust(CapabilitySource.LIVE_PROTOCOL, true)))
        )
        assertFalse(decision.needsUserConfirmation)
        assertFalse(decision.warnings.any { it.code == "COLOR_FROM_INFERENCE" })
        assertFalse(decision.warnings.any { it.code == "CAPABILITY_NOT_LIVE_CONFIRMED" })
    }

    @Test
    fun `an inferred capability never turns into a refusal`() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(printer("solo", capabilityTrust = trust(CapabilitySource.CATALOG_MODEL, false)))
        )
        assertEquals("solo", decision.chosenPrinterId)
        assertTrue(decision.rejected.isEmpty())
    }

    @Test
    fun `a wait estimate costs score and is labelled an estimate`() {
        val unknownWait = PrintDecisionEngine.decide(needs, listOf(printer("a"))).eligible.single()
        val tenMinutes = PrintDecisionEngine.decide(
            needs,
            listOf(printer("a", expectedRemainingMs = 10 * 60_000L))
        ).eligible.single()
        assertTrue(tenMinutes.score < unknownWait.score)
        val estimate = tenMinutes.reasons.first { it.code == "QUEUE_ESTIMATE" }
        assertTrue(estimate.textAr.contains("تقدير"))
        assertTrue(estimate.textAr.contains("10"))
        assertFalse(unknownWait.reasons.any { it.code == "QUEUE_ESTIMATE" })
    }

    @Test
    fun `an unknown wait is not scored as an empty queue`() {
        val unknown = PrintDecisionEngine.decide(needs, listOf(printer("a"))).eligible.single()
        val zero = PrintDecisionEngine.decide(needs, listOf(printer("a", expectedRemainingMs = 0L))).eligible.single()
        assertEquals(zero.score, unknown.score, 0.0001)
    }

    @Test
    fun `the record keeps where the capability came from`() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(printer("a", capabilityTrust = trust(CapabilitySource.CATALOG_MODEL, false)))
        )
        assertTrue(decision.snapshotFacts.any { it.startsWith("capabilityTrust=CATALOG_MODEL") })
        assertTrue(decision.snapshotFacts.any { it.startsWith("queueEstimateMs=unknown") })
    }

    @Test
    fun `the engine ranks on trust and keeps the reason in the decision`() {
        val decision = PrintDecisionEngine.decide(
            needs = needs,
            printers = listOf(
                printer("model", capabilityTrust = trust(CapabilitySource.CATALOG_MODEL, false)),
                printer("live", capabilityTrust = trust(CapabilitySource.LIVE_PROTOCOL, true))
            )
        )
        assertEquals("live", decision.chosenPrinterId)
        // The ranked list is the decision's own eligible list, best first: there is no separate
        // plan object to rank into.
        assertEquals("live", decision.eligible.first().printerId)
        assertTrue(decision.eligible.first { it.printerId == "model" }.reasons.any { it.code.startsWith("CAPABILITY_") })
    }
}
