package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.26: the two checks in its sentence that had no test at mirror head 6794b09.
 *
 * Paper size, colour, resolution, duplex and scaling were already proven at that head
 * (PrintDecisionEngineP1Test, MediaSizeKeyTriStateTest, PrintDecisionEngineTest,
 * AreaCDecisionRowsTest, AreaCLayoutRowsTest, TransportOwnershipScalingTest). What was missing is
 * the paper-type check in both directions and the weight band's own arithmetic: the old weight test
 * only ever used a tray 120 gsm away from the wanted weight, so a band of any width, or no band at
 * all, passed it.
 *
 * Every assertion here drives PrintDecisionEngine.decide and reads the outcome it produced. Nothing
 * asserts that a symbol or a constant exists.
 */
class Row34_26ChecksEvidenceTest {

    private fun tray(gsm: Int? = null, size: String = "iso_a4_210x297mm", type: String = "stationery") =
        ReportedTray(
            id = "t1", name = "Tray 1", mediaSize = size, mediaType = type,
            levelPercent = 60, ready = true, source = "SNMP", ageSeconds = 5, mediaWeightGsm = gsm
        )

    private fun printer(
        mediaTypes: List<String>? = listOf("stationery", "photographic"),
        trays: List<ReportedTray> = listOf(tray())
    ) = PrinterSnapshot(
        printerId = "p1",
        displayName = "Printer 1",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = trays,
        supportedMediaSizes = listOf("iso_a4_210x297mm", "na_letter_8.5x11in"),
        supportedMediaTypes = mediaTypes,
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = 0,
        stateSource = "IPP get-printer-attributes",
        capabilitySource = "IPP get-printer-attributes",
        snapshotAgeSeconds = 5
    )

    /**
     * Fails at the MEDIA_UNSUPPORTED check in PrintDecisionEngine.evaluate (PrintDecisionEngine.kt:342-344)
     * if that check starts rejecting a type the printer does declare, and at the same check if it stops
     * refusing one it does not.
     */
    @Test
    fun `paper type a declared type keeps the printer and an undeclared one refuses it`() {
        val declared = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, mediaType = "photographic"),
            listOf(printer())
        )
        assertEquals("p1", declared.chosenPrinterId)
        assertTrue(declared.rejected.isEmpty())
        assertFalse(declared.warnings.any { it.code == "MEDIA_UNSUPPORTED" })

        // The comparison the engine documents is case-insensitive, so the printer's own casing is not a refusal.
        val declaredInOtherCase = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, mediaType = "Photographic"),
            listOf(printer())
        )
        assertEquals("p1", declaredInOtherCase.chosenPrinterId)
        assertTrue(declaredInOtherCase.rejected.isEmpty())

        val undeclared = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, mediaType = "labels"),
            listOf(printer())
        )
        assertNull(undeclared.chosenPrinterId)
        assertTrue(undeclared.rejected.single().blockers.any { it.code == "MEDIA_UNSUPPORTED" })
    }

    /**
     * The band is +/- 10 percent of the wanted weight, inclusive, and only a tray that reported a weight
     * counts (a tray that reported none keeps the printer eligible, which Batch3RowsTest already covers).
     *
     * Fails at the WEIGHT_UNSUPPORTED condition in PrintDecisionEngine.evaluate
     * (PrintDecisionEngine.kt:321-328) if the band is removed (180 and 220 would then refuse), widened
     * (179 and 221 would then pass), or shifted.
     */
    @Test
    fun `paper weight a tray inside the ten percent band keeps the printer and one outside refuses it`() {
        val needs = JobNeeds(pages = 2, mediaSize = "A4", mediaWeightGsm = 200)

        listOf(180, 200, 220).forEach { gsm ->
            val decision = PrintDecisionEngine.decide(needs, listOf(printer(trays = listOf(tray(gsm = gsm)))))
            assertEquals("$gsm gsm is inside the 180..220 band", "p1", decision.chosenPrinterId)
            assertFalse(
                "$gsm gsm must not be reported as unsupported",
                decision.rejected.any { r -> r.blockers.any { it.code == "WEIGHT_UNSUPPORTED" } }
            )
        }

        listOf(179, 221).forEach { gsm ->
            val decision = PrintDecisionEngine.decide(needs, listOf(printer(trays = listOf(tray(gsm = gsm)))))
            assertNull("$gsm gsm is outside the band", decision.chosenPrinterId)
            assertTrue(
                "$gsm gsm must be refused with WEIGHT_UNSUPPORTED",
                decision.rejected.single().blockers.any { it.code == "WEIGHT_UNSUPPORTED" }
            )
        }
    }
}
