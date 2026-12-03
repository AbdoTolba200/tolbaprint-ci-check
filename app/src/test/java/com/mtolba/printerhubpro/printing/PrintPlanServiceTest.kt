package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rows 29.1, 50.38-50.44: the plan service and the one-line suggestion, through the production entry point. */
class PrintPlanServiceTest {

    private fun printer(
        id: String = "a",
        state: String = "IDLE",
        duplex: Boolean? = true,
        sizes: List<String>? = listOf("iso_a4_210x297mm", "na_letter_8.5x11in")
    ) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = state,
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        supportedMediaSizes = sizes,
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = duplex,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    private val needs = JobNeeds(pages = 6, mediaSize = "iso_a4_210x297mm", colorContent = false)
    private val duplexLast = PrintPlanService.LastChoice("a", "report", duplex = true, atMs = 10)

    @Test
    fun row50_38SuggestionFromThreeSources() {
        val r = PrintPlanService.build(needs, "report", listOf(printer()), lastChoices = listOf(duplexLast))
        val s = assertNotNull(r.suggestion).let { r.suggestion!! }
        assertEquals("DUPLEX", s.code)
        assertEquals(listOf("document", "printer", "last-choice"), s.sources)
    }

    @Test
    fun row50_39OneDismissibleLine() {
        val first = PrintPlanService.build(needs, "report", listOf(printer()), lastChoices = listOf(duplexLast))
        val key = first.suggestion!!.dismissKey
        val again = PrintPlanService.build(
            needs, "report", listOf(printer()), lastChoices = listOf(duplexLast), dismissedKeys = setOf(key)
        )
        assertNull(again.suggestion)
        assertEquals("DISMISSED", again.noSuggestionReason)
    }

    @Test
    fun row50_40SettingsSwitchTurnsSuggestionsOff() {
        val r = PrintPlanService.build(
            needs, "report", listOf(printer()), lastChoices = listOf(duplexLast), suggestionsEnabled = false
        )
        assertNull(r.suggestion)
        assertEquals("SWITCH_OFF", r.noSuggestionReason)
        // the plan itself is still built
        assertEquals("a", r.plan.decision.chosenPrinterId)
    }

    @Test
    fun row50_43UnsupportedSuggestionRefused() {
        val r = PrintPlanService.build(
            needs, "report", listOf(printer(duplex = false)), lastChoices = listOf(duplexLast)
        )
        assertNull(r.suggestion)
        assertEquals("DUPLEX_NOT_SUPPORTED", r.noSuggestionReason)
        val unknown = PrintPlanService.build(
            needs, "report", listOf(printer(duplex = null)), lastChoices = listOf(duplexLast)
        )
        assertNull(unknown.suggestion)
    }

    @Test
    fun row50_43UnreportedSizeIsNotSuggested() {
        val last = PrintPlanService.LastChoice("a", "report", mediaSize = "iso_a3_297x420mm", atMs = 1)
        val r = PrintPlanService.build(needs, "report", listOf(printer()), lastChoices = listOf(last))
        assertNull(r.suggestion)
        assertEquals("SIZE_NOT_REPORTED", r.noSuggestionReason)
        val none = PrintPlanService.build(needs, "report", listOf(printer(sizes = null)), lastChoices = listOf(last))
        assertNull(none.suggestion)
    }

    @Test
    fun row50_44KnownPrinterStateIsNeverOverridden() {
        val r = PrintPlanService.build(
            needs, "report", listOf(printer(state = "STOPPED"), printer(id = "b", state = "STOPPED")),
            lastChoices = listOf(duplexLast)
        )
        assertNull(r.suggestion)
    }

    @Test
    fun row50_41HistoryFromAnotherPrinterOrClassIsIgnored() {
        val other = listOf(
            PrintPlanService.LastChoice("b", "report", duplex = true, atMs = 1),
            PrintPlanService.LastChoice("a", "photo", duplex = true, atMs = 1)
        )
        val r = PrintPlanService.build(needs, "report", listOf(printer()), lastChoices = other)
        assertNull(r.suggestion)
        assertEquals("NO_HISTORY", r.noSuggestionReason)
    }

    @Test
    fun row29_1UserChoiceIsKeptAndPlanComesFromTheServicePath() {
        val r = PrintPlanService.build(
            needs, "report", listOf(printer("a"), printer("b")), userChosenPrinterId = "b"
        )
        assertEquals(PrintOrchestrator.Selection.USER_CHOICE, r.plan.selection)
        assertEquals("b", r.plan.decision.chosenPrinterId)
        assertTrue(r.plan.record.isNotEmpty())
    }
}
