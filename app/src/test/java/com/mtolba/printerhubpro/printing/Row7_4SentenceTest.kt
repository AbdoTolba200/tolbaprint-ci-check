package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 7.4: six named presets; a preset is tied to a printer through the capabilities stamped when
 * it was saved; when the printer's capabilities change or the printer is replaced, the preset is
 * checked before it is applied.
 */
class Row7_4SentenceTest {

    private val oldPrinter = PrinterCapabilityStrings("Tray 1", "A4", "COLOR,MONOCHROME", "NONE,LONG_EDGE")
    private val replacement = PrinterCapabilityStrings("Tray 1", "A4", "MONOCHROME", "NONE")

    @Test
    fun sixNamedPresetsExistWhenACustomOneIsSaved() {
        val custom = NamedPreset(NamedPresetKind.CUSTOM, PrintSettingsRequest(copies = 2))
        assertEquals(
            listOf(
                NamedPresetKind.NORMAL_DOCUMENTS, NamedPresetKind.DRAFT_ECONOMY, NamedPresetKind.HIGH_QUALITY,
                NamedPresetKind.PHOTO_PRINTING, NamedPresetKind.DUPLEX_PRINTING, NamedPresetKind.CUSTOM
            ),
            NamedPresets.all(custom).map { it.kind }
        )
    }

    @Test
    fun aPresetSavedForOnePrinterIsTiedToThatPrintersCapabilities() {
        val stamp = PresetCapabilityStamp.of(oldPrinter)
        assertTrue(stamp.isNotBlank())
        assertEquals(PresetCapabilityCheck.MATCHES, PresetCapabilityStamp.check(stamp, PresetCapabilityStamp.of(oldPrinter)))
    }

    @Test
    fun aReplacedPrinterIsDetectedAndTheOldPresetIsRefusedNotAdjusted() {
        val stamp = PresetCapabilityStamp.of(oldPrinter)
        val now = PresetCapabilityStamp.of(replacement)
        assertEquals(PresetCapabilityCheck.CHANGED, PresetCapabilityStamp.check(stamp, now))

        // The replacement printer lists no long-edge duplex: the duplex preset must not apply.
        val support = PrintSettingsSupport(duplexModes = setOf("NONE"), colorModes = setOf("MONOCHROME"))
        val result = NamedPresets.apply(NamedPresetKind.DUPLEX_PRINTING, support)
        assertFalse(result.applied)
        assertTrue(result.violations.any { it.field == "duplex" })
        // Refused, not adjusted: the preset's own settings are unchanged.
        assertEquals("LONG_EDGE", result.preset?.settings?.duplex)
    }

    @Test
    fun aPrinterThatReportedNothingGivesNoStampAndNoClaim() {
        assertEquals("", PresetCapabilityStamp.of(PrinterCapabilityStrings("", "", "", "")))
        assertEquals(PresetCapabilityCheck.NOT_RECORDED, PresetCapabilityStamp.check("", "anything"))
    }
}
