package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 30.10: a plan is re-checked before it is sent. The warnings the capability, quality and
 * approval work added count as material changes, so they are shown again instead of being sent on
 * reasoning that no longer holds.
 */
class PrintRevalidationMaterialTest {

    private fun trust(source: CapabilitySource, live: Boolean) = CapabilityTrust(
        source = source,
        protocol = if (live) "IPP" else "",
        freshness = if (live) CapabilityFreshness.FRESH else CapabilityFreshness.UNKNOWN,
        ageMs = if (live) 1_000L else -1L,
        confidence = if (live) AttributeConfidence.CONFIRMED else AttributeConfidence.INFERRED,
        liveConfirmed = live,
        note = "قدرات من ${source.label}."
    )

    private fun printer(
        capabilityTrust: CapabilityTrust? = null,
        qualities: List<String>? = null,
        duplex: Boolean? = true
    ) = PrinterSnapshot(
        printerId = "p",
        displayName = "Printer p",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportedQualities = qualities,
        supportsColor = true,
        supportsDuplex = duplex,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5,
        capabilityTrust = capabilityTrust
    )

    private fun previous(shown: List<String> = emptyList(), needsConfirmation: Boolean = false) =
        PrintDecisionRevalidation.fromUi(
            printerId = "p",
            printerName = "Printer p",
            trayId = "t1",
            trayName = "Tray 1",
            duplex = true,
            color = true,
            shownWarnings = shown.map { PrintDecisionRevalidation.ShownWarning("p", it) },
            previouslyNeedsConfirmation = needsConfirmation
        )

    @Test
    fun `a capability that is no longer confirmed is a material change`() {
        val fresh = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, mediaSize = "A4"),
            listOf(printer(capabilityTrust = trust(CapabilitySource.CATALOG_MODEL, false)))
        )
        val result = PrintDecisionRevalidation.compare(previous(), fresh)
        assertFalse(result.valid)
        assertTrue(result.mustReaskUser)
        assertTrue(result.changes.any { it.code == "CAPABILITY_NOT_LIVE_CONFIRMED" })
    }

    @Test
    fun `a warning the user already saw is not raised again`() {
        // The plan's own settings are held equal to what the user saw, so the only thing left to
        // compare is the warning list itself.
        val fresh = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, mediaSize = "A4", colorContent = true, wantsDuplex = true),
            listOf(printer(capabilityTrust = trust(CapabilitySource.CATALOG_MODEL, false)))
        )
        // The user saw both warnings the plan carries (the capability one and the colour one it
        // causes) and already confirmed them, so a re-check of the same plan raises nothing.
        val result = PrintDecisionRevalidation.compare(
            previous(
                shown = listOf("CAPABILITY_NOT_LIVE_CONFIRMED", "COLOR_FROM_INFERENCE"),
                needsConfirmation = true
            ),
            fresh
        )
        assertTrue(result.valid)
        assertTrue(result.changes.isEmpty())
        assertFalse(result.mustReaskUser)
    }

    @Test
    fun `crossing the approval limit is a material change`() {
        val fresh = PrintDecisionEngine.decide(
            JobNeeds(pages = 40, mediaSize = "A4"),
            listOf(printer()),
            DecisionPolicy(approvalPageLimit = 10)
        )
        val result = PrintDecisionRevalidation.compare(previous(), fresh)
        assertTrue(result.changes.any { it.code == "APPROVAL_LIMIT" })
        assertTrue(result.mustReaskUser)
    }

    @Test
    fun `an undeclared quality is a material change`() {
        val fresh = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, mediaSize = "A4", quality = "high"),
            listOf(printer(qualities = null))
        )
        val result = PrintDecisionRevalidation.compare(previous(), fresh)
        assertTrue(result.changes.any { it.code == "QUALITY_UNCONFIRMED" })
        assertTrue(result.mustReaskUser)
    }

    @Test
    fun `a warning that changes nothing about the plan is not material`() {
        val fresh = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, mediaSize = "A4", wantsDuplex = true),
            listOf(printer(duplex = false))
        )
        val result = PrintDecisionRevalidation.compare(previous(), fresh)
        // Duplex became unavailable, so the plan itself changed - the duplex field is compared
        // separately and stays honest. What must NOT happen is the warning alone re-asking the user.
        assertTrue(result.changes.none { it.code == "DUPLEX_UNAVAILABLE" })
    }
}
