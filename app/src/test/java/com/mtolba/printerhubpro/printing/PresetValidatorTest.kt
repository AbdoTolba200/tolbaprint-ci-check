package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for pure preset re-validation (spec §7).
 *
 * Each test exercises one documented rule of [PresetValidator]: adjustments only
 * happen when the printer's supported* strings carry real evidence, unknown
 * evidence means no adjustment, and corrupt (blank) preset fields are INVALID
 * rather than silently guessed.
 */
class PresetValidatorTest {

    private fun validate(
        paperSource: String = PaperSource.AUTO.name,
        paperSize: String = PaperSize.A4.name,
        colorMode: String = ColorMode.MONO.name,
        duplexMode: String = DuplexMode.SIMPLEX.name,
        supportedPaperSources: String = "",
        supportedPaperSizes: String = "",
        supportedColorModes: String = "",
        supportedDuplexModes: String = ""
    ) = PresetValidator.validate(
        protocol = PrinterProtocol.AUTO.name,
        paperSource = paperSource,
        paperSize = paperSize,
        quality = PrintQuality.NORMAL.name,
        colorMode = colorMode,
        duplexMode = duplexMode,
        margins = "عادي",
        supportedPaperSources = supportedPaperSources,
        supportedPaperSizes = supportedPaperSizes,
        supportedColorModes = supportedColorModes,
        supportedDuplexModes = supportedDuplexModes
    )

    // ---- VALID baseline ----

    @Test
    fun `preset consistent with reported capabilities is valid`() {
        val validation = validate(
            paperSize = PaperSize.A4.name,
            paperSource = PaperSource.TRAY1.name,
            supportedPaperSizes = "A4,LETTER",
            supportedPaperSources = "TRAY1,TRAY2"
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
        assertTrue(validation.adjustments.isEmpty())
        assertEquals(PaperSize.A4, validation.resolved.paperSize)
        assertEquals(PaperSource.TRAY1, validation.resolved.paperSource)
    }

    @Test
    fun `blank supported strings carry no evidence so nothing is adjusted`() {
        val validation = validate(
            paperSize = PaperSize.A5.name,
            paperSource = PaperSource.MP.name,
            colorMode = ColorMode.COLOR.name,
            duplexMode = DuplexMode.DUPLEX_LONG.name
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
        assertTrue(validation.adjustments.isEmpty())
    }

    // ---- paper size rule ----

    @Test
    fun `unsupported paper size adjusts to unknown even when a4 is reported`() {
        val validation = validate(
            paperSize = PaperSize.A5.name,
            supportedPaperSizes = "A4,LETTER"
        )
        assertEquals(PresetValidationResult.ADJUSTED, validation.result)
        assertEquals(1, validation.adjustments.size)
        val adjustment = validation.adjustments.first()
        assertEquals("paperSize", adjustment.field)
        assertEquals(PaperSize.A5.name, adjustment.from)
        assertEquals(PaperSize.UNKNOWN.name, adjustment.to)
        assertEquals(PaperSize.UNKNOWN, validation.resolved.paperSize)
        assertTrue(adjustment.reason.isNotBlank())
    }

    @Test
    fun `unsupported paper size adjusts to unknown when a4 missing`() {
        val validation = validate(
            paperSize = PaperSize.A4.name,
            supportedPaperSizes = "LEGAL,LETTER"
        )
        assertEquals(PresetValidationResult.ADJUSTED, validation.result)
        assertEquals(PaperSize.UNKNOWN, validation.resolved.paperSize)
    }

    @Test
    fun `raw ipp size tokens still match the preset size`() {
        val validation = validate(
            paperSize = PaperSize.A4.name,
            supportedPaperSizes = "iso_a4_210x297mm,na_letter_8.5x11in"
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
        assertTrue(validation.adjustments.isEmpty())
    }

    @Test
    fun `size list without any recognizable token adjusts to unknown`() {
        val validation = validate(
            paperSize = PaperSize.A4.name,
            supportedPaperSizes = "BANANA,UNKNOWN_SIZE"
        )
        assertEquals(PresetValidationResult.ADJUSTED, validation.result)
        assertEquals(PaperSize.UNKNOWN, validation.resolved.paperSize)
        assertEquals(PaperSize.UNKNOWN.name, validation.adjustments.single().to)
    }

    // ---- paper source rule ----

    @Test
    fun `unsupported paper source adjusts to auto`() {
        val validation = validate(
            paperSource = PaperSource.TRAY2.name,
            supportedPaperSources = "TRAY1"
        )
        assertEquals(PresetValidationResult.ADJUSTED, validation.result)
        val adjustment = validation.adjustments.single()
        assertEquals("paperSource", adjustment.field)
        assertEquals(PaperSource.TRAY2.name, adjustment.from)
        assertEquals(PaperSource.AUTO.name, adjustment.to)
        assertEquals(PaperSource.AUTO, validation.resolved.paperSource)
    }

    @Test
    fun `raw tray tokens match reported sources`() {
        val validation = validate(
            paperSource = PaperSource.MP.name,
            supportedPaperSources = "multi-purpose"
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
    }

    // ---- color mode rule ----

    @Test
    fun `color requested on reported mono printer adjusts to mono`() {
        val validation = validate(
            colorMode = ColorMode.COLOR.name,
            supportedColorModes = "MONO"
        )
        assertEquals(PresetValidationResult.ADJUSTED, validation.result)
        val adjustment = validation.adjustments.single()
        assertEquals("colorMode", adjustment.field)
        assertEquals(ColorMode.COLOR.name, adjustment.from)
        assertEquals(ColorMode.MONO.name, adjustment.to)
        assertEquals(ColorMode.MONO, validation.resolved.colorMode)
    }

    @Test
    fun `color requested on color capable printer stays`() {
        val validation = validate(
            colorMode = ColorMode.COLOR.name,
            supportedColorModes = "MONO,COLOR"
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
    }

    @Test
    fun `auto only color list is not evidence of mono printer`() {
        val validation = validate(
            colorMode = ColorMode.COLOR.name,
            supportedColorModes = "AUTO"
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
        assertTrue(validation.adjustments.isEmpty())
    }

    // ---- duplex rule ----

    @Test
    fun `duplex requested on non duplex printer adjusts to simplex`() {
        val validation = validate(
            duplexMode = DuplexMode.DUPLEX_LONG.name,
            supportedDuplexModes = "SIMPLEX"
        )
        assertEquals(PresetValidationResult.ADJUSTED, validation.result)
        val adjustment = validation.adjustments.single()
        assertEquals("duplexMode", adjustment.field)
        assertEquals(DuplexMode.DUPLEX_LONG.name, adjustment.from)
        assertEquals(DuplexMode.SIMPLEX.name, adjustment.to)
        assertEquals(DuplexMode.SIMPLEX, validation.resolved.duplexMode)
    }

    @Test
    fun `raw two sided tokens count as duplex evidence`() {
        val validation = validate(
            duplexMode = DuplexMode.DUPLEX_SHORT.name,
            supportedDuplexModes = "one-sided,two-sided-short-edge"
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
    }

    @Test
    fun `simplex preset never triggers duplex adjustment`() {
        val validation = validate(
            duplexMode = DuplexMode.SIMPLEX.name,
            supportedDuplexModes = "SIMPLEX"
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
    }

    // ---- INVALID: corrupt blank preset fields ----

    @Test
    fun `blank paper size preset is invalid with arabic reason`() {
        val validation = validate(paperSize = "   ")
        assertEquals(PresetValidationResult.INVALID, validation.result)
        assertTrue(validation.reasons.isNotEmpty())
        assertTrue(validation.reasons.first().isNotBlank())
    }

    @Test
    fun `blank color mode preset is invalid`() {
        val validation = validate(colorMode = "")
        assertEquals(PresetValidationResult.INVALID, validation.result)
    }

    // ---- combined adjustments and passthrough fields ----

    @Test
    fun `multiple mismatches produce several adjustments at once`() {
        val validation = validate(
            paperSource = PaperSource.TRAY2.name,
            paperSize = PaperSize.LEGAL.name,
            colorMode = ColorMode.COLOR.name,
            duplexMode = DuplexMode.DUPLEX_SHORT.name,
            supportedPaperSources = "TRAY1",
            supportedPaperSizes = "A4",
            supportedColorModes = "MONO",
            supportedDuplexModes = "SIMPLEX"
        )
        assertEquals(PresetValidationResult.ADJUSTED, validation.result)
        assertEquals(4, validation.adjustments.size)
        assertEquals(PaperSource.AUTO, validation.resolved.paperSource)
        assertEquals(PaperSize.UNKNOWN, validation.resolved.paperSize)
        assertEquals(ColorMode.MONO, validation.resolved.colorMode)
        assertEquals(DuplexMode.SIMPLEX, validation.resolved.duplexMode)
    }

    @Test
    fun `protocol quality and margins pass through unchanged`() {
        val validation = PresetValidator.validate(
            protocol = PrinterProtocol.IPP.name,
            paperSource = PaperSource.AUTO.name,
            paperSize = PaperSize.A4.name,
            quality = PrintQuality.HIGH.name,
            colorMode = ColorMode.MONO.name,
            duplexMode = DuplexMode.SIMPLEX.name,
            margins = "ضيّق",
            supportedPaperSources = "AUTO",
            supportedPaperSizes = "A4",
            supportedColorModes = "MONO",
            supportedDuplexModes = "SIMPLEX"
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
        assertEquals(PrinterProtocol.IPP, validation.resolved.protocol)
        assertEquals(PrintQuality.HIGH, validation.resolved.quality)
        assertEquals("ضيّق", validation.resolved.margins)
    }

    @Test
    fun `case insensitive supported names match preset values`() {
        val validation = validate(
            paperSize = PaperSize.A4.name,
            supportedPaperSizes = "a4"
        )
        assertEquals(PresetValidationResult.VALID, validation.result)
    }
}
