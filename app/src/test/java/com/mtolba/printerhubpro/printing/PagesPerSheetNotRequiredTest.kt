package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A validation call does not have to carry a pages-per-sheet value.
 *
 * The bridge sends the value only when someone chose one, and nobody choosing is the ordinary case:
 * initializePrintDraft never seeds pagesPerSheet. The host used to count that absence as a missing
 * argument, answer "not checked", and the setup screen then refused to open the confirmation - for a
 * healthy printer that had reported its settings. Gate run 48209415241 is that: the tap on Confirm
 * printing landed on a visible, clickable button, the screen did not change, and nothing in the
 * artifacts said why, because the refusal was a SnackBar that had gone by the time the step gave up.
 *
 * 1 is this vocabulary's "no n-up", which is the same rule PrintPayload.toJobSettingsRequest applies
 * on the send path, so nothing here invents a value the person did not pick: no n-up is what the
 * printer does when it is told nothing.
 */
class PagesPerSheetNotRequiredTest {

    @Test
    fun noPagesPerSheetChosenIsOnePagePerSheetAndNotABrokenCall() {
        val settings = jobSettingsFromValidationCall(copies = 1, pagesPerSheet = null, collate = true)!!
        assertEquals(1, settings.pagesPerSheet)
        assertEquals(1, settings.copies)
    }

    @Test
    fun aChosenPagesPerSheetIsCheckedAsChosen() {
        val settings = jobSettingsFromValidationCall(copies = 2, pagesPerSheet = 4, collate = false)!!
        assertEquals(4, settings.pagesPerSheet)
        assertEquals(2, settings.copies)
    }

    @Test
    fun theRequiredArgumentsAreStillRequired() {
        assertNull(jobSettingsFromValidationCall(copies = null, pagesPerSheet = null, collate = true))
        assertNull(jobSettingsFromValidationCall(copies = 1, pagesPerSheet = null, collate = null))
    }

    @Test
    fun aPrinterThatListsOnlyTwoAndFourDoesNotRefuseAJobWithNoNUp() {
        val limits = JobSettingLimits(
            copiesMin = 1,
            copiesMax = 99,
            pagesPerSheetSupported = listOf(2, 4),
            collationSupported = null
        )
        val settings = jobSettingsFromValidationCall(copies = 1, pagesPerSheet = null, collate = true)!!
        val violations = JobSettingsValidator.validate(settings, limits)
        assertTrue(
            "no pagesPerSheet violation for a job that asked for no n-up",
            violations.none { it.field == "pagesPerSheet" }
        )
    }

    @Test
    fun aPrinterThatReportedItsListsIsActuallyCheckedRatherThanReadAsNoLimits() {
        // The other half of the sweep: the host must not answer "nothing to check" for a printer that
        // did report, because that answer is what the screen used to read as a refusal.
        val limits = JobSettingLimits.fromPrinterReport(
            capabilitiesJson = "{}",
            paperSizes = "A4,LEGAL,LETTER",
            paperSources = "AUTO,tray-1",
            colorModes = "MONOCHROME",
            duplexModes = "SIMPLEX,DUPLEX",
            qualities = "DRAFT,NORMAL",
            mediaTypes = "stationery"
        )
        assertTrue("a printer that reported its lists has limits to check", limits.hasAnyLimit)
        val settings = jobSettingsFromValidationCall(copies = 1, pagesPerSheet = null, collate = true)!!
        assertTrue(
            "a default job passes the host's own validator against those limits",
            JobSettingsValidator.validate(settings, limits).isEmpty()
        )
    }
}
