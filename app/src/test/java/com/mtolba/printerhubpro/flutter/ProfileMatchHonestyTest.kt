package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * A printer that is not in model_profiles.json gets NO profile. Real file, real profiles. The "old result" in each
 * comment is from running the 7a48dbc matcher (family fallback and substring scoring) against the same data.
 * Written, not run under Gradle (needs the Android build).
 */
class ProfileMatchHonestyTest {
    private val cat: ModelProfilesCatalog = ModelProfilesCatalog.fromJson(
        listOf("src/main/assets/printer_models/model_profiles.json", "app/src/main/assets/printer_models/model_profiles.json")
            .map(::File).first { it.exists() }.readText()
    )

    private fun p(name: String, brand: String, kind: String = "NetworkPrinter") =
        PrinterDevice(name = name, ip = "10.0.0.5", brandHint = brand, modelHint = name, deviceKind = kind)

    private fun profileOf(name: String, brand: String) = cat.match(p(name, brand), null).profile?.canonicalName

    @Test fun canonImageClassMf445dwIsNotAnInkTank() {
        // old: family fallback returned Canon PIXMA G3410 because "imageclass" contains the letter g.
        assertNull(profileOf("Canon imageCLASS MF445dw", "Canon"))
    }

    @Test fun otherLaserAndInkjetModelsGetNoProfileOfAnotherModel() {
        // old: HP Color LaserJet Pro M454dn and HP LaserJet Pro M15w -> M404dn; DeskJet 2755e -> OfficeJet Pro 9020;
        // Epson EcoTank L3150 -> L3250; Brother HL-L5100DN Laser -> MFC-L2710DW.
        assertNull(profileOf("HP Color LaserJet Pro M454dn", "HP"))
        assertNull(profileOf("HP LaserJet Pro M15w", "HP"))
        assertNull(profileOf("HP DeskJet 2755e", "HP"))
        assertNull(profileOf("Epson EcoTank L3150", "Epson"))
        assertNull(profileOf("Brother HL-L5100DN Laser", "Brother"))
    }

    @Test fun aSubstringOfAnAliasIsNotAMatch() {
        // old: Lexmark MS421dw hit the alias "ms421" as a substring and matched MS421dn at confidence 0.9.
        assertNull(profileOf("Lexmark MS421dw", "Lexmark"))
    }

    @Test fun noProfileIsReportedAsNoneNotAsAFamily() {
        val m = cat.match(p("Canon imageCLASS MF445dw", "Canon"), null)
        assertNull(m.profile); assertEquals("none", m.matchMethod); assertEquals(0.0, m.matchConfidence, 0.0)
    }

    @Test fun anExactModelNameStillMatches() {
        val m = cat.match(p("HP LaserJet Pro M404dn", "HP"), null)
        assertEquals("HP LaserJet Pro M404dn", m.profile?.canonicalName)
    }

    @Test fun anEarlierCatalogAnswerIsNotEvidence() {
        val d = PrinterDevice(name = "Office printer", ip = "10.0.0.5", catalogModelName = "HP LaserJet Pro M404dn")
        assertNull(cat.match(d, null).profile)
    }

    @Test fun fieldsNamingDifferentModelsGiveNoProfile() {
        val d = PrinterDevice(name = "HP LaserJet Pro M404dn", ip = "10.0.0.5", modelHint = "Brother HL-L2350DW")
        assertNull(cat.match(d, null).profile)
    }
}
