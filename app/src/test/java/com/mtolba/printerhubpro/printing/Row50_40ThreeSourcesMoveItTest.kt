package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Row 50.40: the suggestion is built from three sources - the document's classification, the printer's
 * confirmed capabilities, and the user's last choices for the same classification on the same printer.
 *
 * The page's own note on the row: the three-source claim was a header claim in the test file, not a test -
 * the existing case asserts the sources list and one DUPLEX outcome, and nothing showed that any of the three
 * actually moves the answer. So each source is varied here on its own, everything else held still, and the
 * answer must move with it:
 *  - vary the document class: the history recorded for "report" must stop applying to "photo";
 *  - vary the printer's reported capability: the same history must stop producing a duplex suggestion on a
 *    printer that never reported duplex;
 *  - vary the last choice: the same printer and the same document class must produce the other suggestion.
 *
 * What must turn these red:
 *  - dropping the document class from the history filter: case A would keep suggesting across classes;
 *  - offering a candidate the printer did not report: case B would return DUPLEX again;
 *  - reading the history as a constant, or taking a different record: case C would keep returning DUPLEX.
 *
 * What this does not do: it does not read the sentence the screen shows - the wording is row 4's witness - and
 * it does not prove the history was recorded correctly, only that whatever is recorded is used as one of three
 * inputs.
 */
class Row50_40ThreeSourcesMoveItTest {

    private fun printer(id: String = "a", duplex: Boolean? = true) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm", "na_letter_8.5x11in"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = duplex,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    private val duplexJob = JobNeeds(pages = 6, mediaSize = "iso_a4_210x297mm", colorContent = false)
    private val duplexLast = PrintPlanService.LastChoice("a", "report", duplex = true, atMs = 10)

    @Test
    fun `the document's classification is one of the three sources`() {
        val same = PrintPlanService.build(duplexJob, "report", listOf(printer()), lastChoices = listOf(duplexLast))
        assertEquals("DUPLEX", assertNotNull(same.suggestion).let { same.suggestion!!.code })

        // Same printer, same history, different classification: the history is for "report", so it says
        // nothing about a photo.
        val other = PrintPlanService.build(duplexJob, "photo", listOf(printer()), lastChoices = listOf(duplexLast))
        assertNull(other.suggestion)
        assertEquals("NO_HISTORY", other.noSuggestionReason)
    }

    @Test
    fun `the printer's confirmed capability is one of the three sources`() {
        val reported = PrintPlanService.build(duplexJob, "report", listOf(printer(duplex = true)), lastChoices = listOf(duplexLast))
        assertEquals("DUPLEX", reported.suggestion!!.code)

        // The same history on a printer that never reported duplex: the suggestion is refused rather than
        // offered and then ignored.
        val unreported = PrintPlanService.build(duplexJob, "report", listOf(printer(duplex = false)), lastChoices = listOf(duplexLast))
        assertNull(unreported.suggestion)
        assertEquals("DUPLEX_NOT_SUPPORTED", unreported.noSuggestionReason)

        // And "did not say" is not "cannot": the capability is unknown, and an unknown is not a yes.
        val unknown = PrintPlanService.build(duplexJob, "report", listOf(printer(duplex = null)), lastChoices = listOf(duplexLast))
        assertNull(unknown.suggestion)
    }

    @Test
    fun `the last choice is one of the three sources`() {
        val colourJob = JobNeeds(pages = 6, mediaSize = "iso_a4_210x297mm", colorContent = true)
        val duplexSuggestion = PrintPlanService.build(colourJob, "report", listOf(printer()), lastChoices = listOf(duplexLast))
        assertEquals("DUPLEX", duplexSuggestion.suggestion!!.code)

        // Same job, same printer, same classification; only what the person chose last time changes.
        val monoLast = PrintPlanService.LastChoice("a", "report", color = false, atMs = 11)
        val monoSuggestion = PrintPlanService.build(colourJob, "report", listOf(printer()), lastChoices = listOf(monoLast))
        assertEquals("MONO", monoSuggestion.suggestion!!.code)
        assertEquals(listOf("document", "printer", "last-choice"), monoSuggestion.suggestion!!.sources)
    }
}
