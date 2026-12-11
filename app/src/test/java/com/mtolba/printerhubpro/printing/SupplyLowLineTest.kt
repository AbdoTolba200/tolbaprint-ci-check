package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §31.11: warn when a colour or a consumable is low enough to affect the job.
 *
 * The spec states no percentage, so the LOW line is the app's own choice, and the choice is one line
 * for the whole app: 15 percent or below is low, inclusive. This test pins that boundary on the three
 * places that decide it, so a later edit cannot quietly move one of them back to 10 or make it
 * exclusive:
 *
 *  - the supply warning in PrintDecisionEngine.supplyWarnings (SUPPLY_LOW, with its channel),
 *  - the tray warning in PrintDecisionEngine.chooseTray and PaperSelectionGuard.verifyManualTray (TRAY_LOW),
 *  - PaperSelectionGuard.suggestMonochrome, which must not suggest monochrome unless black is above the line.
 *
 * Boundary tests use 15 (low) and 16 (not low) on purpose: 8 and 3 pass under either threshold, which is
 * why the old tests did not catch the two thresholds disagreeing.
 */
class SupplyLowLineTest {

    private fun printer(
        supplies: List<ReportedSupply> = listOf(ReportedSupply("K", SupplyKind.TONER, 60, "SNMP", 5)),
        trayLevel: Int? = 60
    ) = PrinterSnapshot(
        printerId = "p1",
        displayName = "P1",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", trayLevel, true, "SNMP", 5)),
        supplies = supplies,
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    private fun tray(level: Int?) =
        ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", level, true, "SNMP", 5)

    @Test
    fun `the policy default is fifteen percent for supplies and for paper`() {
        val policy = DecisionPolicy()
        assertEquals(15, policy.lowSupplyThresholdPercent)
        assertEquals(15, policy.lowPaperThresholdPercent)
    }

    @Test
    fun `a supply at exactly fifteen percent is low`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 10, colorContent = false),
            listOf(printer(supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 15, "SNMP", 5))))
        )
        val warning = decision.warnings.firstOrNull { it.code == "SUPPLY_LOW" && it.params?.get("channel") == "K" }
        assertNotNull(warning)
        assertTrue(warning!!.textAr.contains("15%"))
    }

    @Test
    fun `a supply at sixteen percent is not low`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 10, colorContent = false),
            listOf(printer(supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 16, "SNMP", 5))))
        )
        assertFalse(decision.warnings.any { it.code == "SUPPLY_LOW" && it.params?.get("channel") == "K" })
    }

    @Test
    fun `a tray at exactly fifteen percent warns in the decision and stays chosen`() {
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 10), listOf(printer(trayLevel = 15)))
        assertEquals("t1", decision.tray.trayId)
        assertTrue(decision.warnings.any { it.code == "TRAY_LOW" })
    }

    @Test
    fun `a tray at sixteen percent is reported, not warned about`() {
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 10), listOf(printer(trayLevel = 16)))
        assertEquals("t1", decision.tray.trayId)
        assertFalse(decision.warnings.any { it.code == "TRAY_LOW" })
    }

    @Test
    fun `the guard calls fifteen low and sixteen reported`() {
        val low = PaperSelectionGuard.verifyManualTray(JobNeeds(), tray(15))
        assertTrue(low.compatible)
        assertTrue(low.warnings.any { it.code == "TRAY_LOW" })

        val reported = PaperSelectionGuard.verifyManualTray(JobNeeds(), tray(16))
        assertTrue(reported.compatible)
        assertFalse(reported.warnings.any { it.code == "TRAY_LOW" })
        assertTrue(reported.reasons.any { it.code == "TRAY_LEVEL" })
    }

    @Test
    fun `monochrome is suggested at exactly fifteen and not at sixteen`() {
        val needs = JobNeeds(pages = 5, colorContent = true)
        val blackFine = ReportedSupply("K", SupplyKind.TONER, 60, "SNMP", 5)

        val atFifteen = PaperSelectionGuard.suggestMonochrome(
            needs,
            printer(supplies = listOf(blackFine, ReportedSupply("C", SupplyKind.TONER, 15, "SNMP", 5)))
        )
        assertNotNull(atFifteen)
        assertEquals("MONO_FALLBACK_AVAILABLE", atFifteen!!.code)

        val atSixteen = PaperSelectionGuard.suggestMonochrome(
            needs,
            printer(supplies = listOf(blackFine, ReportedSupply("C", SupplyKind.TONER, 16, "SNMP", 5)))
        )
        assertNull(atSixteen)
    }

    @Test
    fun `black at fifteen blocks the monochrome suggestion`() {
        val needs = JobNeeds(pages = 5, colorContent = true)
        val bothLow = printer(
            supplies = listOf(
                ReportedSupply("K", SupplyKind.TONER, 15, "SNMP", 5),
                ReportedSupply("C", SupplyKind.TONER, 15, "SNMP", 5)
            )
        )
        assertNull(PaperSelectionGuard.suggestMonochrome(needs, bothLow))
    }
}
