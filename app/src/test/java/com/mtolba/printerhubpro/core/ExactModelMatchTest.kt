package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * bestModelMatch returns a model only on an exact normalized alias hit on one entry. Otherwise null, so the caller
 * (OnlinePrinterIdentityResolver) falls through to its cache and online path. The aliases below are copied from
 * assets/catalog/printer_catalog.json. The expected-wrong results in the comments are from a Python port of the old
 * scoring, not from running the old Kotlin. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class ExactModelMatchTest {
    private val cat = PrinterKnowledgeCatalog.fromJson("""
    {"schemaVersion":1,"models":[
      {"vendor":"HP","canonicalName":"HP LaserJet Pro M404dn","aliases":["hp laserjet pro m404dn","laserjet m404dn","hp m404dn"]},
      {"vendor":"HP","canonicalName":"HP OfficeJet Pro 9020","aliases":["hp officejet pro 9020","officejet 9020","hp 9020"]},
      {"vendor":"Epson","canonicalName":"Epson EcoTank L3250","aliases":["epson ecotank l3250","epson l3250","ecotank l3250"]},
      {"vendor":"Brother","canonicalName":"Brother MFC-L2710DW","aliases":["brother mfc l2710dw","mfc-l2710dw","brother l2710dw"]},
      {"vendor":"Canon","canonicalName":"Canon PIXMA G3410","aliases":["canon pixma g3410","pixma g3410","canon g3410"]},
      {"vendor":"HP","canonicalName":"Twin A","aliases":["twin x"]},
      {"vendor":"HP","canonicalName":"Twin B","aliases":["Twin X"]}
    ]}""")

    private fun p(name: String = "", model: String = "", brand: String = "", title: String = "", catalogName: String = "") =
        PrinterDevice(name = name, ip = "10.0.0.5", modelHint = model, brandHint = brand, webTitle = title, catalogModelName = catalogName)

    @Test fun hpSmartTank7301IsNotShownAsLaserJetM404dn() {
        // Old: tied with OfficeJet at score 14 on the token "hp", broken by longer name -> the LaserJet.
        assertNull(cat.bestModelMatch(p(name = "HP Smart Tank 7301", model = "HP Smart Tank 7301", brand = "HP")))
        assertNull(cat.bestModelMatch("HP Smart Tank 7301", "HP"))
    }

    @Test fun brotherMfcL8900cdwIsNotShownAsMfcL2710dw() {
        // Old: matched on the shared token "mfc".
        assertNull(cat.bestModelMatch(p(model = "Brother MFC-L8900CDW", brand = "Brother")))
    }

    @Test fun epsonEt2810IsNotShownAsEcoTankL3250() {
        assertNull(cat.bestModelMatch(p(model = "EPSON ET-2810", brand = "Epson")))
    }

    @Test fun aFamilyNameOrAPrefixIsNotAModel() {
        assertNull(cat.bestModelMatch("HP LaserJet"))
        assertNull(cat.bestModelMatch("Canon PIXMA"))
        assertNull("prefix of m404dn", cat.bestModelMatch("HP LaserJet Pro M404"))
    }

    @Test fun anExactAliasStillResolvesIgnoringCasePunctuationAndNoiseWords() {
        assertEquals("HP LaserJet Pro M404dn", cat.bestModelMatch(p(model = "HP LaserJet Pro M404dn", brand = "HP"))?.canonicalName)
        assertEquals("Canon PIXMA G3410", cat.bestModelMatch("PIXMA G3410 Series")?.canonicalName)
        assertEquals("Brother MFC-L2710DW", cat.bestModelMatch(p(name = "MFC-L2710DW"))?.canonicalName)
    }

    @Test fun twoModelsSharingAnAliasGiveNull() {
        assertNull(cat.bestModelMatch("Twin X"))
    }

    @Test fun fieldsNamingDifferentModelsGiveNull() {
        assertNull(cat.bestModelMatch(p(model = "HP M404dn", name = "HP 9020")))
    }

    @Test fun anEarlierCatalogAnswerIsNotEvidence() {
        // catalogModelName holds a previous (possibly wrong) catalog answer; it must not make the next match.
        assertNull(cat.bestModelMatch(p(name = "Office printer", catalogName = "HP LaserJet Pro M404dn")))
    }

    @Test fun vendorOrKindTextAloneIsNotAModel() {
        assertNull(cat.bestModelMatch(p(name = "HP", brand = "HP")))
    }
}
