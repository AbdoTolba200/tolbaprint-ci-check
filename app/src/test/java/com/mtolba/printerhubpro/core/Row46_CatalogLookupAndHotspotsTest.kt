package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rows 46.2 and 46.4, the parts a JVM can prove from a catalog document held in memory (no network, so this is also the
 * offline fallback path): lookup by Device ID and by company+model+Device ID, one hit only; provenance gates the image;
 * hotspots are read and malformed ones dropped. NOT covered: the real asset file, a downloadable update (46.3 has no
 * code), contribution review, and showing the image on a device (46.4 acceptance). Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row46_CatalogLookupAndHotspotsTest {
    private val json = """
    {"schemaVersion":1,"models":[
      {"vendor":"HP","canonicalName":"LaserJet Pro M404","aliases":["LaserJet Pro M404"],"deviceId":"MFG:HP;CMD:PJL,PCL;MDL:LaserJet Pro M404;",
       "image":"img/m404.png","imageSource":"hp.com","imageLicense":"press","lastVerified":"2026-11-01","confidence":"high",
       "visual":{"hotspots":[{"id":"k","component":"toner","label":"Black","dataKey":"ink:K","x":0.4,"y":0.6},
                             {"id":"bad","component":"x","x":1.5,"y":0.2},{"id":"bad2","component":"y","x":0.1}]}},
      {"vendor":"HP","canonicalName":"OtherA","aliases":["OtherA"],"deviceId":"MFG:HP;MDL:Twin;"},
      {"vendor":"HP","canonicalName":"OtherB","aliases":["OtherB"],"deviceId":"mfg:hp;mdl:twin"},
      {"vendor":"Brother","canonicalName":"HL-L2350DW","aliases":["HL-L2350DW"],"image":"img/b.png","confidence":"unverified"}
    ]}"""
    private val cat = PrinterKnowledgeCatalog.fromJson(json)

    @Test fun deviceIdLookupIgnoresCaseSpacesAndTrailingSemicolon() {
        assertEquals("LaserJet Pro M404", cat.findByDeviceId("mfg:hp;cmd:pjl,pcl;mdl:laserjet  pro m404")?.canonicalName)
        assertEquals("LaserJet Pro M404", cat.findByDeviceId(" MFG:HP;CMD:PJL,PCL;MDL:LaserJet Pro M404 ")?.canonicalName)
    }

    @Test fun noMatchBlankOrAmbiguousGivesNull() {
        assertNull(cat.findByDeviceId("MFG:Canon;MDL:X;"))
        assertNull(cat.findByDeviceId("  "))
        assertNull("two models share this Device ID", cat.findByDeviceId("MFG:HP;MDL:Twin;"))
    }

    @Test fun exactLookupNeedsCompanyModelAndDeviceId() {
        val id = "MFG:HP;CMD:PJL,PCL;MDL:LaserJet Pro M404;"
        assertNotNull(cat.findExact("hp", "laserjet pro m404", id))
        assertNull(cat.findExact("Brother", "LaserJet Pro M404", id))
        assertNull(cat.findExact("HP", "Wrong", id))
        assertNull(cat.findExact("HP", "LaserJet Pro M404", "MFG:HP;MDL:Twin;"))
        assertNull(cat.findExact("", "LaserJet Pro M404", id))
    }

    @Test fun imageIsDisplayableOnlyWithFullProvenanceAndNotUnverified() {
        assertEquals("img/m404.png", cat.findByDeviceId("MFG:HP;CMD:PJL,PCL;MDL:LaserJet Pro M404;")?.displayableImage)
        assertNull(cat.bestModelMatch("HL-L2350DW")?.displayableImage)
    }

    @Test fun hotspotsAreReadAndMalformedOnesAreDropped() {
        val h = cat.bestModelMatch("LaserJet Pro M404")!!.hotspots
        assertEquals(1, h.size)
        assertEquals("k", h[0].id); assertEquals("toner", h[0].component); assertEquals("ink:K", h[0].dataKey)
        assertEquals(0.4, h[0].x, 0.0); assertEquals(0.6, h[0].y, 0.0)
        assertTrue(cat.bestModelMatch("HL-L2350DW")!!.hotspots.isEmpty())
    }

    @Test fun anUnreadableDocumentGivesAnEmptyCatalogNotACrash() {
        val empty = PrinterKnowledgeCatalog.fromJson("not json")
        assertTrue(empty.allModels().isEmpty()); assertNull(empty.findByDeviceId("MFG:HP;"))
    }
}
