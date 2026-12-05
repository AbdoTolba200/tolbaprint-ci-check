package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The alias rule, on the real model_profiles.json: another spelling of the same model is exact (part numbers shown);
 * a sibling SKU, an unverified model or an ambiguous prefix is the closest profile (no part numbers); a model with a
 * different consumable gets no profile. Written, not run under Gradle.
 */
class AliasRuleTest {
    private val cat: ModelProfilesCatalog = ModelProfilesCatalog.fromJson(
        listOf("src/main/assets/printer_models/model_profiles.json", "app/src/main/assets/printer_models/model_profiles.json")
            .map(::File).first { it.exists() }.readText()
    )

    private fun m(model: String) = cat.match(PrinterDevice(name = model, ip = "10.0.0.5", modelHint = model), null)

    @Test fun otherSpellingsOfTheSameModelAreExactAndKeepTheirPartNumbers() {
        val spellings = mapOf(
            "M404dn" to "HP LaserJet Pro M404dn", "M404" to "HP LaserJet Pro M404dn", "LaserJet Pro M404" to "HP LaserJet Pro M404dn",
            "9020" to "HP OfficeJet Pro 9020", "OJP 9020" to "HP OfficeJet Pro 9020",
            "WC 6515" to "Xerox WorkCentre 6515", "6515" to "Xerox WorkCentre 6515",
            "iR2425" to "Canon imageRUNNER 2425", "IR2425" to "Canon imageRUNNER 2425",
            "L2710DW" to "Brother MFC-L2710DW", "L2350DW" to "Brother HL-L2350DW"
        )
        for ((name, canonical) in spellings) {
            val r = m(name)
            assertEquals(name, canonical, r.profile?.canonicalName)
            assertEquals(name, "exact", r.matchMethod)
            assertTrue(name, r.profile!!.components.any { r.partNumberFor(it) != null })
        }
    }

    @Test fun siblingUnverifiedAndPrefixNamesAreTheClosestProfileWithNoPartNumber() {
        for ((name, canonical) in mapOf(
            "M404dw" to "HP LaserJet Pro M404dn", "G3411" to "Canon PIXMA G3410",
            "MS421dtn" to "Lexmark MS421dn", "MS421" to "Lexmark MS421dn"
        )) {
            val r = m(name)
            assertEquals(name, canonical, r.profile?.canonicalName)
            assertEquals(name, "alias", r.matchMethod)
            assertTrue(name, r.profile!!.components.all { r.partNumberFor(it) == null })
        }
    }

    @Test fun et2810HasNoProfileBecauseItsBottleIsNotTheL3250s() {
        // Epson lists ET-2810 as bottle 104 (Europe) / 522 (AU, NZ) and L3250 as 103.
        val r = m("ET-2810")
        assertNull(r.profile); assertEquals("none", r.matchMethod)
    }

    @Test fun anAliasIsNeverBothExactAndClosestAndNoNameBelongsToTwoProfiles() {
        val seen = mutableMapOf<String, String>()
        for (p in cat.allProfiles()) {
            assertTrue(p.id, p.aliases.map { it.lowercase() }.intersect(p.closestAliases.map { it.lowercase() }.toSet()).isEmpty())
            for (a in p.aliases + p.closestAliases) {
                val prev = seen.put(a.lowercase(), p.id)
                assertTrue("$a is on $prev and ${p.id}", prev == null || prev == p.id)
            }
        }
    }
}
