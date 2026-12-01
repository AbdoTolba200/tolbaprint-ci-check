package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Test

class PrinterCategoryResolverTest {

    @Test
    fun labelProfileAndHintWin() {
        assertEquals(PrinterCategory.LABEL, PrinterCategoryResolver.of(profileKey = "label_printer_80"))
        assertEquals(PrinterCategory.LABEL, PrinterCategoryResolver.of(imageHint = "label-thermal"))
        assertEquals(PrinterCategory.LABEL, PrinterCategoryResolver.of(deviceKind = "LabelOrThermal"))
        assertEquals(PrinterCategory.LABEL, PrinterCategoryResolver.of(identity = "Zebra ZD420 label printer"))
    }

    @Test
    fun receiptAndThermalPrinters() {
        assertEquals(
            PrinterCategory.THERMAL,
            PrinterCategoryResolver.of(identity = "Epson TM-T20III receipt printer")
        )
        assertEquals(PrinterCategory.THERMAL, PrinterCategoryResolver.of(vendorProfile = "Thermal Transfer"))
    }

    @Test
    fun laserProfilesAndHints() {
        assertEquals(PrinterCategory.LASER, PrinterCategoryResolver.of(imageHint = "laser-office"))
        assertEquals(PrinterCategory.LASER, PrinterCategoryResolver.of(imageHint = "mfp-enterprise"))
        assertEquals(PrinterCategory.LASER, PrinterCategoryResolver.of(profileKey = "xerox_workcentre_88"))
        assertEquals(PrinterCategory.LASER, PrinterCategoryResolver.of(identity = "Canon iR-2425 imagerunner"))
        assertEquals(PrinterCategory.LASER, PrinterCategoryResolver.of(vendorProfile = "Samsung Legacy Laser"))
    }

    @Test
    fun inkjetProfilesAndHints() {
        assertEquals(PrinterCategory.INKJET, PrinterCategoryResolver.of(imageHint = "inktank"))
        assertEquals(PrinterCategory.INKJET, PrinterCategoryResolver.of(imageHint = "photo-pixma"))
        assertEquals(PrinterCategory.INKJET, PrinterCategoryResolver.of(profileKey = "epson_ink_91"))
        assertEquals(PrinterCategory.INKJET, PrinterCategoryResolver.of(identity = "Canon PIXMA G3410"))
        assertEquals(PrinterCategory.INKJET, PrinterCategoryResolver.of(identity = "HP OfficeJet Pro 9020"))
    }

    @Test
    fun unknownIsGenericNeverAGuess() {
        assertEquals(PrinterCategory.GENERIC, PrinterCategoryResolver.of())
        assertEquals(PrinterCategory.GENERIC, PrinterCategoryResolver.of(profileKey = "generic_55"))
        assertEquals(PrinterCategory.GENERIC, PrinterCategoryResolver.of(profileKey = "virtual_mobile_fallback"))
        // Brother's office profile does not say laser or inkjet, so it stays generic.
        assertEquals(
            PrinterCategory.GENERIC,
            PrinterCategoryResolver.of(
                profileKey = "brother_office_74",
                imageHint = "cube-office",
                vendorProfile = "Brother Business",
                identity = "Brother MFC-L2710DW"
            )
        )
        assertEquals(PrinterCategory.GENERIC, PrinterCategoryResolver.of(identity = "جهاز غير معروف"))
    }

    @Test
    fun wordsOnlyMatchWholeTokens() {
        assertEquals(PrinterCategory.GENERIC, PrinterCategoryResolver.of(identity = "Zebralaser 9000"))
        assertEquals(PrinterCategory.INKJET, PrinterCategoryResolver.of(identity = "DeskJet 2720e"))
    }

    @Test
    fun profileKeyWithConfidenceSuffixStillMatches() {
        assertEquals(PrinterCategory.LABEL, PrinterCategoryResolver.of(profileKey = "label_printer_61"))
        assertEquals(PrinterCategory.INKJET, PrinterCategoryResolver.of(profileKey = "canon_photo_93"))
        assertEquals(PrinterCategory.LASER, PrinterCategoryResolver.of(profileKey = "kyocera_ecosys_70"))
    }

    @Test
    fun keysAreStableAndFromKeyFallsBack() {
        assertEquals("inkjet", PrinterCategory.INKJET.key)
        assertEquals("laser", PrinterCategory.LASER.key)
        assertEquals("thermal", PrinterCategory.THERMAL.key)
        assertEquals("label", PrinterCategory.LABEL.key)
        assertEquals("generic", PrinterCategory.GENERIC.key)
        assertEquals(PrinterCategory.LASER, PrinterCategory.fromKey(" LASER "))
        assertEquals(PrinterCategory.GENERIC, PrinterCategory.fromKey("something-new"))
    }
}
