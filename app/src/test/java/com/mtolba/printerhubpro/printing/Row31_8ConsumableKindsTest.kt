package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 31.8: a drum, fuser, waste box and maintenance kit are each their own consumable kind, and none
 * of them is ever treated as colour ink.
 *
 * At mirror head 6794b09 only the drum's kind was proven (PrintDecisionInputsTest, "v2 channel array
 * is read with its kind"), and only a drum and a fuser were proven not to trigger the monochrome
 * suggestion (PaperSelectionGuardMonoTest, "low drum or fuser never suggests monochrome"). The other
 * three kinds had no test on either side.
 *
 * Robolectric only because the ink levels arrive as org.json.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row31_8ConsumableKindsTest {

    private fun device(inkJson: String) = PrinterDevice(
        id = "p1",
        name = "Printer p1",
        ip = "192.168.1.10",
        inkLevelsJson = inkJson
    )

    /**
     * Fails at the supplyKind table in PrintDecisionInputs (PrintDecisionInputs.kt:150-158) if a kind
     * falls back to INK or to OTHER: a drum, fuser, waste box or maintenance kit reported under its own
     * kind is then shown as ink, and the low-supply warning names the wrong consumable.
     */
    @Test
    fun `a drum a fuser a waste box and a maintenance kit each keep their own kind`() {
        val json = """
            {"channels":[
              {"channel":"K","level":60,"kind":"toner","source":"SNMP"},
              {"channel":"DK","level":20,"kind":"drum","source":"SNMP"},
              {"channel":"PC","level":18,"kind":"photoconductor","source":"SNMP"},
              {"channel":"F","level":40,"kind":"fuser","source":"SNMP"},
              {"channel":"W","level":30,"kind":"waste_toner","source":"SNMP"},
              {"channel":"MK","level":70,"kind":"maintenance_kit","source":"SNMP"}
            ]}
        """.trimIndent()
        val kinds = PrintDecisionInputs.snapshot(device(json)).supplies.associate { it.channel to it.kind }

        assertEquals(6, kinds.size)
        assertEquals(SupplyKind.TONER, kinds["K"])
        assertEquals(SupplyKind.DRUM, kinds["DK"])
        assertEquals(SupplyKind.DRUM, kinds["PC"])
        assertEquals(SupplyKind.FUSER, kinds["F"])
        assertEquals(SupplyKind.WASTE_TONER, kinds["W"])
        assertEquals(SupplyKind.MAINTENANCE_KIT, kinds["MK"])
    }

    /**
     * The channel labels here deliberately do not name the part: only the reported kind says what the
     * consumable is, which is the classification the row is about.
     *
     * Fails at isColourant in PaperSelectionGuard (PaperSelectionGuard.kt:132-139) if the kind filter is
     * dropped: a low drum, fuser, waste box or maintenance kit would then be read as a low colour
     * channel and the app would suggest printing a colour document in monochrome for a maintenance item.
     */
    @Test
    fun `a low drum fuser waste box or maintenance kit never triggers the monochrome suggestion`() {
        val colourJob = JobNeeds(pages = 2, colorContent = true)

        fun snapshot(supplies: List<ReportedSupply>) = PrinterSnapshot(
            printerId = "p1",
            displayName = "Printer 1",
            protocol = "IPP",
            reachable = true,
            operationalState = "IDLE",
            supplies = supplies,
            stateSource = "SNMP prtMarkerSupplies",
            capabilitySource = "IPP",
            snapshotAgeSeconds = 5
        )

        val onlyMaintenanceIsLow = snapshot(
            listOf(
                ReportedSupply("C", SupplyKind.INK, 80, "SNMP", 5),
                ReportedSupply("K", SupplyKind.INK, 90, "SNMP", 5),
                ReportedSupply("DK", SupplyKind.DRUM, 1, "SNMP", 5),
                ReportedSupply("F", SupplyKind.FUSER, 1, "SNMP", 5),
                ReportedSupply("W", SupplyKind.WASTE_TONER, 2, "SNMP", 5),
                ReportedSupply("MK", SupplyKind.MAINTENANCE_KIT, 3, "SNMP", 5)
            )
        )
        assertNull(
            "no colour ink is low, so there is nothing honest to suggest",
            PaperSelectionGuard.suggestMonochrome(colourJob, onlyMaintenanceIsLow)
        )

        val colourInkLowToo = snapshot(
            listOf(
                ReportedSupply("C", SupplyKind.INK, 4, "SNMP", 5),
                ReportedSupply("K", SupplyKind.INK, 90, "SNMP", 5),
                ReportedSupply("DK", SupplyKind.DRUM, 1, "SNMP", 5)
            )
        )
        val reason = PaperSelectionGuard.suggestMonochrome(colourJob, colourInkLowToo)
        assertNotNull(reason)
        assertEquals("MONO_FALLBACK_AVAILABLE", reason!!.code)
        assertTrue(
            "the suggestion must be about the colour ink, not the drum: ${reason.textAr}",
            reason.textAr.startsWith("C:")
        )
    }
}
