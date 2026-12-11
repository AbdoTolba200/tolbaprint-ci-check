package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6k0-consumers: the output bins the tray JSON has carried since 6k0, and what the engine now does with
 * them. The rule is narrow on purpose - a bin stops a print only when the printer says FULL, and an
 * unreported bin is unknown rather than either full or empty.
 */
class OutputBinGuardTest {

    private val needs = JobNeeds(pages = 1, mediaSize = "A4")

    private fun snapshot(
        id: String,
        bins: List<ReportedBin> = emptyList(),
        isDefault: Boolean = false
    ) = PrinterSnapshot(
        printerId = id,
        displayName = id,
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray(id = "tray-1", name = "Tray 1", mediaSize = "A4", levelPercent = 80, ready = true, source = "SNMP")),
        outputBins = bins,
        supportedMediaSizes = listOf("A4"),
        supportsColor = true,
        supportsDuplex = true,
        isDefault = isDefault,
        stateSource = "PrinterDevice.status",
        capabilitySource = "PrinterDevice.supported* lists",
        snapshotAgeSeconds = 5
    )

    private fun codes(decision: PrintDecision) = decision.warnings.map { it.code }

    @Test
    fun everyBinFullStopsThePrinterBeforeTheJobGoesOut() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(snapshot("p1", listOf(ReportedBin("Top bin", "FULL", 0, "SNMP"))))
        )
        assertNull("a printer with nowhere to put the sheet is not chosen", decision.chosenPrinterId)
        val blocker = decision.rejected.single().blockers.first { it.code == "OUTPUT_BIN_FULL" }
        assertTrue("the refusal names the full bin", blocker.textAr.contains("Top bin"))
    }

    @Test
    fun oneFullBinAmongTwoIsAWarningNotAStop() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(
                snapshot(
                    "p1",
                    listOf(ReportedBin("Top bin", "FULL", 0, "SNMP"), ReportedBin("Rear bin", "READY", 100, "SNMP"))
                )
            )
        )
        assertEquals("p1", decision.chosenPrinterId)
        assertTrue("the user still hears about the full bin", codes(decision).contains("OUTPUT_BIN_FULL"))
        assertTrue(decision.warnings.first { it.code == "OUTPUT_BIN_FULL" }.textAr.contains("Top bin"))
    }

    @Test
    fun aBinWithRoomSaysNothing() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(snapshot("p1", listOf(ReportedBin("Top bin", "READY", 100, "SNMP"))))
        )
        assertEquals("p1", decision.chosenPrinterId)
        assertTrue("no output-bin noise when the bin is fine", codes(decision).none { it.startsWith("OUTPUT_BIN") })
    }

    @Test
    fun anUndescribedBinIsUnknownNotEmpty() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(snapshot("p1", listOf(ReportedBin("Top bin", "NOT_REPORTED", null, "SNMP"))))
        )
        assertEquals("p1", decision.chosenPrinterId)
        assertTrue(codes(decision).contains("OUTPUT_BIN_UNKNOWN"))
        assertTrue("never claim a bin is full when it was not reported full", codes(decision).none { it == "OUTPUT_BIN_FULL" })
    }

    @Test
    fun aPrinterThatReportsNoBinAtAllSaysNothing() {
        val decision = PrintDecisionEngine.decide(needs, listOf(snapshot("p1", emptyList())))
        assertEquals("p1", decision.chosenPrinterId)
        assertTrue("no bins reported is silence, not a warning", codes(decision).none { it.startsWith("OUTPUT_BIN") })
    }

    @Test
    fun theFullBinSteersTheChoiceToTheOtherPrinter() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(
                snapshot("p1", listOf(ReportedBin("Top bin", "FULL", 0, "SNMP")), isDefault = true),
                snapshot("p2", listOf(ReportedBin("Top bin", "READY", 100, "SNMP")))
            )
        )
        assertEquals("the printer with room wins even against the default", "p2", decision.chosenPrinterId)
    }

    @Test
    fun theBinIsPartOfTheFactsTheDecisionWasBuiltOn() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(snapshot("p1", listOf(ReportedBin("Top bin", "READY", 100, "SNMP"))))
        )
        assertTrue(
            "the record shows the bin state it read",
            decision.snapshotFacts.any { it.startsWith("outputBins=") && it.contains("Top bin:READY") }
        )
    }

    @Test
    fun aFullBinNextToAnUndescribedOneIsAWarningNotAStop() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(
                snapshot(
                    "p1",
                    listOf(ReportedBin("Top bin", "FULL", 0, "SNMP"), ReportedBin("Rear bin", "NOT_REPORTED", null, "SNMP"))
                )
            )
        )
        assertEquals("one bin is still unknown, so the printer is not refused", "p1", decision.chosenPrinterId)
        assertTrue(codes(decision).contains("OUTPUT_BIN_FULL"))
        assertTrue(decision.rejected.isEmpty())
    }

    @Test
    fun anUnnamedFullBinNeverRendersAsEmptyParentheses() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(snapshot("p1", listOf(ReportedBin("", "FULL", 0, "SNMP"))))
        )
        val text = decision.rejected.single().blockers.first { it.code == "OUTPUT_BIN_FULL" }.textAr
        assertTrue("the unnamed bin is shown as ?", text.contains("(?)"))
        assertTrue("and never as an empty parenthesis", !text.contains("( )") && !text.contains("()"))
    }

    @Test
    fun theRefusalCarriesTheSnapshotAge() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(snapshot("p1", listOf(ReportedBin("Top bin", "FULL", 0, "SNMP"))))
        )
        val text = decision.rejected.single().blockers.first { it.code == "OUTPUT_BIN_FULL" }.textAr
        assertTrue("the message says how old the reading is", text.contains("5"))
    }

    @Test
    fun aPartlyFullPrinterLosesToACleanOneOnATie() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(
                snapshot(
                    "p1",
                    listOf(ReportedBin("Top bin", "FULL", 0, "SNMP"), ReportedBin("Rear bin", "READY", 100, "SNMP"))
                ),
                snapshot("p2", listOf(ReportedBin("Top bin", "READY", 100, "SNMP")))
            )
        )
        assertEquals("the clean printer wins the tie", "p2", decision.chosenPrinterId)
    }

    @Test
    fun anIppPrinterWithNoBinListCanStillStopOnTheOutputArea() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(
                snapshot("p1", emptyList()).copy(stateReasons = listOf("output-area-full"))
            )
        )
        assertNull("the output area is full, so nothing can be printed", decision.chosenPrinterId)
        assertTrue(
            decision.rejected.single().blockers.any {
                it.code == "STATE_BLOCKS_PRINTING" && it.params?.get("state")?.uppercase() == "OUTPUT-AREA-FULL"
            }
        )
    }

    @Test
    fun anAlmostFullOutputAreaIsAWarning() {
        val decision = PrintDecisionEngine.decide(
            needs,
            listOf(
                snapshot("p1", emptyList()).copy(stateReasons = listOf("output-area-almost-full"))
            )
        )
        assertEquals("p1", decision.chosenPrinterId)
        assertTrue(codes(decision).contains("OUTPUT_AREA_ALMOST_FULL"))
    }
}
