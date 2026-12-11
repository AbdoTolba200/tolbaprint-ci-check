package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Low" is at or below 15 percent everywhere: the supply warning, the paper warning and the
 * monochrome suggestion. A user value stored in settings still wins over the default (SettingsStore).
 * Earlier the supply default was 10 with a strict comparison, so a supply at 15% read OK while the
 * display read it LOW. No existing test used a level between 10 and 15.
 */
class LowThresholdBoundaryTest {

    private fun snapshot(
        supplies: List<ReportedSupply> = listOf(ReportedSupply("K", SupplyKind.TONER, 80, "SNMP", 5)),
        trayLevel: Int? = 80
    ) = PrinterSnapshot(
        printerId = "p1", displayName = "P1", protocol = "IPP", reachable = true,
        operationalState = "IDLE", stateReasons = emptyList(),
        trays = listOf(ReportedTray("t1", "Tray 1", "A4", "plain", trayLevel, true, "SNMP", 5)),
        supplies = supplies,
        supportedMediaSizes = listOf("A4"), supportedMediaTypes = listOf("plain"),
        supportsColor = true, supportsDuplex = true, queuedJobs = 0, isDefault = false,
        stateSource = "IPP get-printer-attributes", capabilitySource = "IPP get-printer-attributes",
        snapshotAgeSeconds = 10
    )

    private fun supplyWarns(level: Int): Boolean {
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, colorContent = false),
            listOf(snapshot(supplies = listOf(ReportedSupply("K", SupplyKind.TONER, level, "SNMP", 5))))
        )
        return d.warnings.any { it.code == "SUPPLY_LOW" && it.params?.get("channel") == "K" }
    }

    private fun trayWarns(level: Int): Boolean {
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 2, mediaSize = "A4"), listOf(snapshot(trayLevel = level)))
        return d.warnings.any { it.code == "TRAY_LOW" }
    }

    @Test
    fun `default low supply threshold is 15`() {
        assertEquals(15, DecisionPolicy().lowSupplyThresholdPercent)
        assertEquals(15, DecisionPolicy().lowPaperThresholdPercent)
    }

    @Test
    fun `supply at 14 and 15 is low and at 16 is not`() {
        assertTrue(supplyWarns(14))
        assertTrue(supplyWarns(15))
        assertFalse(supplyWarns(16))
    }

    @Test
    fun `decision tray at 14 and 15 is low and at 16 is not`() {
        assertTrue(trayWarns(14))
        assertTrue(trayWarns(15))
        assertFalse(trayWarns(16))
    }

    @Test
    fun `a stored policy value still wins over the default`() {
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, colorContent = false),
            listOf(snapshot(supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 12, "SNMP", 5)))),
            DecisionPolicy(lowSupplyThresholdPercent = 10)
        )
        assertFalse(d.warnings.any { it.code == "SUPPLY_LOW" && it.params?.get("channel") == "K" })
    }

    private fun monoSuggestion(cyan: Int, black: Int = 80) = PaperSelectionGuard.suggestMonochrome(
        JobNeeds(pages = 5, colorContent = true),
        snapshot(
            supplies = listOf(
                ReportedSupply("K", SupplyKind.TONER, black, "SNMP", 5),
                ReportedSupply("C", SupplyKind.TONER, cyan, "SNMP", 5)
            )
        )
    )

    @Test
    fun `monochrome is suggested for colour at 14 and 15 and not at 16`() {
        assertNotNull(monoSuggestion(14))
        assertNotNull(monoSuggestion(15))
        assertNull(monoSuggestion(16))
    }

    @Test
    fun `no monochrome suggestion when black is also at 15`() {
        assertNull(monoSuggestion(cyan = 3, black = 15))
        assertNotNull(monoSuggestion(cyan = 3, black = 16))
    }
}
