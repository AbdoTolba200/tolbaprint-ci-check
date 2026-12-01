package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 7c P1: what may and may not trigger the monochrome suggestion. */
class PaperSelectionGuardMonoTest {

    private fun snap(supplies: List<ReportedSupply>) = PrinterSnapshot(
        printerId = "p1",
        displayName = "Printer 1",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        supplies = supplies
    )

    private val colourJob = JobNeeds(pages = 1, colorContent = true)

    @Test
    fun `low drum or fuser never suggests monochrome`() {
        val supplies = listOf(
            ReportedSupply("C", SupplyKind.INK, 80),
            ReportedSupply("Drum", SupplyKind.DRUM, 2),
            ReportedSupply("Fuser", SupplyKind.FUSER, 1),
            ReportedSupply("K", SupplyKind.INK, 90)
        )
        assertNull(PaperSelectionGuard.suggestMonochrome(colourJob, snap(supplies)))
    }

    @Test
    fun `a low colour ink still suggests monochrome`() {
        val supplies = listOf(
            ReportedSupply("C", SupplyKind.INK, 3),
            ReportedSupply("K", SupplyKind.INK, 90)
        )
        val reason = PaperSelectionGuard.suggestMonochrome(colourJob, snap(supplies))
        assertNotNull(reason)
        assertEquals("MONO_FALLBACK_AVAILABLE", reason!!.code)
    }

    @Test
    fun `black named anything other than K is still black`() {
        listOf("K", "BK", "Black", "Black Toner", "black ink").forEach { name ->
            val supplies = listOf(
                ReportedSupply("C", SupplyKind.INK, 80),
                ReportedSupply(name, SupplyKind.TONER, 2)
            )
            assertNull("$name must count as black", PaperSelectionGuard.suggestMonochrome(colourJob, snap(supplies)))
        }
    }

    @Test
    fun `monochrome job never suggests monochrome`() {
        val supplies = listOf(
            ReportedSupply("C", SupplyKind.INK, 1),
            ReportedSupply("K", SupplyKind.INK, 90)
        )
        assertNull(PaperSelectionGuard.suggestMonochrome(JobNeeds(pages = 1, colorContent = false), snap(supplies)))
    }

    @Test
    fun `unknown colour level does not trigger`() {
        val supplies = listOf(
            ReportedSupply("C", SupplyKind.INK, null),
            ReportedSupply("K", SupplyKind.INK, 90)
        )
        assertNull(PaperSelectionGuard.suggestMonochrome(colourJob, snap(supplies)))
    }
}
