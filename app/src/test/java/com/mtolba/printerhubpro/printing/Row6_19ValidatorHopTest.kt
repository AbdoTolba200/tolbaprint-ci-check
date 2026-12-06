package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.19, the validator hop: the n-up the user picked is the one the validator judges.
 *
 * Two lies made this row look finished when it was not. `toJobSettingsRequest` wrote
 * pagesPerSheet = 1 unconditionally, so the validator never saw a 4-up; and the limits read
 * pagesPerSheetSupported as null for every printer, so even a passed-through value would have been
 * checked against nothing. Both are fixed here.
 *
 * What these tests prove: the value the validator sees, and its verdict against the printer's own
 * `number-up-supported` list. They do not prove the printer obeys the attribute - the Rust wire
 * test and a real device are the evidence for that - and they do not cover the Android framework
 * path, which cannot carry n-up at all: PrintAttributes has no number-up in the public API, so
 * there is nothing there to set and nothing to assert.
 */
class Row6_19ValidatorHopTest {

    private fun payload(pagesPerSheet: Int? = null) = PrintPayload(
        protocol = PrinterProtocol.IPP,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "Normal",
        pagesPerSheet = pagesPerSheet
    )

    private fun limits(capabilitiesJson: String) = JobSettingLimits.fromPrinterReport(
        capabilitiesJson = capabilitiesJson,
        paperSizes = "",
        paperSources = "",
        colorModes = "",
        duplexModes = "",
        qualities = "",
        mediaTypes = ""
    )

    @Test
    fun `a four up reaches the validator as four, not as one`() {
        // Fails on the old code: it wrote 1 here whatever the payload said.
        assertEquals(4, payload(4).toJobSettingsRequest().pagesPerSheet)
        // Nothing asked for is one-up, which is what this vocabulary means by 1.
        assertEquals(1, payload(null).toJobSettingsRequest().pagesPerSheet)
    }

    @Test
    fun `a four up aimed at a printer that advertised one and two is refused`() {
        val violations = JobSettingsValidator.validate(
            payload(4).toJobSettingsRequest(),
            limits("""{"ippNumberUpSupported":[1,2]}""")
        )
        assertTrue(
            "a 4-up the printer never advertised must be refused, not sent",
            violations.any { it.field == "pagesPerSheet" }
        )
    }

    @Test
    fun `a value the printer advertised passes`() {
        val violations = JobSettingsValidator.validate(
            payload(4).toJobSettingsRequest(),
            limits("""{"ippNumberUpSupported":[1,2,4]}""")
        )
        assertTrue(violations.isEmpty())
    }

    @Test
    fun `a printer that said nothing about n up refuses nothing`() {
        // Silence is not a refusal: the printer never reported number-up-supported, so the app has
        // no evidence either way and sends the labelled request instead of blocking the job.
        val silent = limits("""{"ippMinMarginMm":5}""")
        assertNull(silent.pagesPerSheetSupported)
        assertTrue(JobSettingsValidator.validate(payload(4).toJobSettingsRequest(), silent).isEmpty())
    }

    @Test
    fun `a job that asked for nothing is never refused for n up`() {
        assertTrue(
            JobSettingsValidator.validate(
                payload(null).toJobSettingsRequest(),
                limits("""{"ippNumberUpSupported":[1,2]}""")
            ).isEmpty()
        )
    }

    @Test
    fun `the limits come from the printer's own reported list`() {
        assertEquals(listOf(1, 2, 4), limits("""{"ippNumberUpSupported":[1,2,4]}""").pagesPerSheetSupported)
    }
}
