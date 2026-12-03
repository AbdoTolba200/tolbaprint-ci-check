package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** §7.4: the six named presets, and the rule that one is validated before it is applied. */
class NamedPresetsTest {

    @Test
    fun theSpecsSixPresetsAreAllOffered() {
        val kinds = NamedPresets.all().map { it.kind }
        assertEquals(
            listOf(
                NamedPresetKind.NORMAL_DOCUMENTS,
                NamedPresetKind.DRAFT_ECONOMY,
                NamedPresetKind.HIGH_QUALITY,
                NamedPresetKind.PHOTO_PRINTING,
                NamedPresetKind.DUPLEX_PRINTING
            ),
            kinds
        )
        // The sixth is the user's own, and it appears only when one is saved.
        assertNull(NamedPresets.of(NamedPresetKind.CUSTOM))
        val custom = NamedPreset(NamedPresetKind.NORMAL_DOCUMENTS, PrintSettingsRequest(copies = 3))
        assertEquals(6, NamedPresets.all(custom).size)
        assertEquals(NamedPresetKind.CUSTOM, NamedPresets.all(custom).last().kind)
    }

    @Test
    fun everyPresetHasAnArabicLabel() {
        for (kind in NamedPresetKind.values()) {
            assertTrue(kind.name, kind.arabicLabel.isNotBlank())
        }
    }

    @Test
    fun aPresetAppliesWhenThePrinterSupportsIt() {
        val support = PrintSettingsSupport(
            qualities = setOf("Draft", "High"),
            mediaTypes = setOf("Photo"),
            duplexModes = setOf("none", "long-edge"),
            resolutions = setOf("1200x1200"),
            borderlessSupported = true,
            pagesPerSheet = setOf(1, 2),
            scalingModes = setOf("fit", "fill")
        )
        for (kind in NamedPresets.fixed().map { it.kind }) {
            assertTrue(kind.name, NamedPresets.apply(kind, support).applied)
        }
    }

    @Test
    fun aPresetIsRefusedNotAdjustedWhenThePrinterChanged() {
        // A monochrome, simplex printer that reports no photo media: the photo preset is refused.
        val support = PrintSettingsSupport(
            mediaTypes = setOf("Plain"),
            borderlessSupported = false,
            duplexModes = setOf("none")
        )
        val photo = NamedPresets.apply(NamedPresetKind.PHOTO_PRINTING, support)
        assertFalse(photo.applied)
        assertTrue(photo.violations.any { it.field == "mediaType" })
        assertTrue(photo.violations.any { it.field == "borderless" })

        val duplex = NamedPresets.apply(NamedPresetKind.DUPLEX_PRINTING, support)
        assertFalse(duplex.applied)
        assertTrue(duplex.violations.any { it.field == "duplex" })

        // The refusal leaves the preset's own settings untouched - nothing was rewritten to fit.
        assertEquals("PHOTO", photo.preset?.settings?.mediaType)
        assertTrue(photo.preset?.settings?.borderless == true)
    }

    @Test
    fun aPrinterThatReportedNothingTakesAnyPreset() {
        for (kind in NamedPresets.fixed().map { it.kind }) {
            assertTrue(kind.name, NamedPresets.apply(kind, PrintSettingsSupport()).applied)
        }
    }

    @Test
    fun applyingTheCustomPresetWithoutOneSaysSo() {
        val application = NamedPresets.apply(NamedPresetKind.CUSTOM, PrintSettingsSupport())
        assertNull(application.preset)
        assertFalse(application.applied)
        assertEquals("preset", application.violations.single().field)
    }

    @Test
    fun theCustomPresetIsTheUsersOwnSettings() {
        val custom = NamedPreset(NamedPresetKind.CUSTOM, PrintSettingsRequest(copies = 4, quality = "Draft"))
        val application = NamedPresets.apply(NamedPresetKind.CUSTOM, PrintSettingsSupport(), custom)
        assertTrue(application.applied)
        assertEquals(4, application.preset?.settings?.copies)
        assertEquals(NamedPresetKind.CUSTOM, application.preset?.kind)
    }

    @Test
    fun theFixedPresetsAskForWhatTheirNamesSay() {
        val draft = NamedPresets.of(NamedPresetKind.DRAFT_ECONOMY)!!.settings
        assertEquals("DRAFT", draft.quality)
        assertEquals(2, draft.pagesPerSheet)

        val high = NamedPresets.of(NamedPresetKind.HIGH_QUALITY)!!.settings
        assertEquals("HIGH", high.quality)

        val duplex = NamedPresets.of(NamedPresetKind.DUPLEX_PRINTING)!!.settings
        assertEquals("LONG_EDGE", duplex.duplex)
        assertEquals("LONG_EDGE", duplex.duplexEdge)

        val photo = NamedPresets.of(NamedPresetKind.PHOTO_PRINTING)!!.settings
        assertEquals("PHOTO", photo.mediaType)
        assertTrue(photo.borderless)

        val normal = NamedPresets.of(NamedPresetKind.NORMAL_DOCUMENTS)!!.settings
        assertEquals("NONE", normal.duplex)
        assertEquals(1, normal.copies)
    }
}
