package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 7.3 order of events on a send: PresetValidator adapts a stored default the printer does not
 * list (and says so through its adjustments), then JobSettingsValidator refuses only what is still
 * unsupported. Settings with no adaptation (quality, media type, anything the user chose outright
 * on a plan) are refused. This tests the two pure steps in that order; the repository wiring
 * (PrinterRepository.buildPayload and the send guard) needs a device-free repository fake that does
 * not exist at head, so it is not covered here.
 */
class Row7_3GuardAfterAdaptationTests {

    private fun validatePreset(
        paperSize: String = "UNKNOWN", paperSource: String = "AUTO",
        color: String = "AUTO", duplex: String = "AUTO",
        sizes: String = "", sources: String = "", colors: String = "", duplexes: String = ""
    ) = PresetValidator.validate(
        protocol = "AUTO", paperSource = paperSource, paperSize = paperSize, quality = "UNKNOWN",
        colorMode = color, duplexMode = duplex, margins = "",
        supportedPaperSources = sources, supportedPaperSizes = sizes,
        supportedColorModes = colors, supportedDuplexModes = duplexes
    )

    private fun limits(
        sizes: String = "", sources: String = "", colors: String = "", duplex: String = "",
        qualities: String = "", types: String = ""
    ) = JobSettingLimits.fromPrinterReport("", sizes, sources, colors, duplex, qualities, types)

    @Test
    fun `duplex the printer lacks is adapted to one-sided, reported, and then passes the guard`() {
        val v = validatePreset(duplex = "DUPLEX_LONG", duplexes = "one-sided")
        assertEquals(PresetValidationResult.ADJUSTED, v.result)
        assertEquals(listOf("duplexMode"), v.adjustments.map { it.field })
        assertEquals(DuplexMode.SIMPLEX, v.resolved.duplexMode)
        val afterAdaptation = JobSettingsRequest(1, 1, false, duplexMode = v.resolved.duplexMode)
        assertTrue(JobSettingsValidator.validate(afterAdaptation, limits(duplex = "one-sided")).isEmpty())
    }

    @Test
    fun `duplex with no fallback path is refused by the guard`() {
        val unadapted = JobSettingsRequest(1, 1, false, duplexMode = DuplexMode.DUPLEX_LONG)
        assertEquals(
            listOf("duplexMode"),
            JobSettingsValidator.validate(unadapted, limits(duplex = "one-sided")).map { it.field }
        )
    }

    @Test
    fun `colour on a mono printer is adapted to mono, reported, and then passes the guard`() {
        val v = validatePreset(color = "COLOR", colors = "monochrome")
        assertEquals(PresetValidationResult.ADJUSTED, v.result)
        assertEquals(listOf("colorMode"), v.adjustments.map { it.field })
        assertEquals(ColorMode.MONO, v.resolved.colorMode)
        val afterAdaptation = JobSettingsRequest(1, 1, false, colorMode = v.resolved.colorMode)
        assertTrue(JobSettingsValidator.validate(afterAdaptation, limits(colors = "monochrome")).isEmpty())
        val unadapted = JobSettingsRequest(1, 1, false, colorMode = ColorMode.COLOR)
        assertEquals(
            listOf("colorMode"),
            JobSettingsValidator.validate(unadapted, limits(colors = "monochrome")).map { it.field }
        )
    }

    @Test
    fun `paper size and tray the printer lacks are adapted to printer decides, reported, then pass`() {
        val v = validatePreset(
            paperSize = "A5", paperSource = "TRAY2",
            sizes = "iso_a4_210x297mm", sources = "tray-1"
        )
        assertEquals(PresetValidationResult.ADJUSTED, v.result)
        assertEquals(setOf("paperSize", "paperSource"), v.adjustments.map { it.field }.toSet())
        assertEquals(PaperSize.UNKNOWN, v.resolved.paperSize)
        assertEquals(PaperSource.AUTO, v.resolved.paperSource)
        val after = JobSettingsRequest(1, 1, false, paperSize = v.resolved.paperSize, paperSource = v.resolved.paperSource)
        assertTrue(JobSettingsValidator.validate(after, limits(sizes = "iso_a4_210x297mm", sources = "tray-1")).isEmpty())
        val unadapted = JobSettingsRequest(1, 1, false, paperSize = PaperSize.A5, paperSource = PaperSource.TRAY2)
        assertEquals(
            setOf("paperSize", "paperSource"),
            JobSettingsValidator.validate(unadapted, limits(sizes = "iso_a4_210x297mm", sources = "tray-1"))
                .map { it.field }.toSet()
        )
    }

    @Test
    fun `quality and media type have no fallback and are refused when unlisted`() {
        val l = limits(qualities = "3,4", types = "stationery")
        val r = JobSettingsRequest(
            1, 1, false,
            quality = com.mtolba.printerhubpro.model.PrintQuality.HIGH, mediaType = "envelope"
        )
        assertEquals(setOf("quality", "mediaType"), JobSettingsValidator.validate(r, l).map { it.field }.toSet())
    }

    @Test
    fun `a settings that nothing adapted and the printer lists passes untouched`() {
        val v = validatePreset(duplex = "DUPLEX_LONG", duplexes = "one-sided,two-sided-long-edge")
        assertEquals(PresetValidationResult.VALID, v.result)
        assertTrue(v.adjustments.isEmpty())
    }
}
