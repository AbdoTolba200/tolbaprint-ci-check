package com.mtolba.printerhubpro.core.catalog

import org.junit.Assert.*
import org.junit.Test

class CatalogIndexTest {
    private val index = CatalogIndex.parse(
        CatalogTestSupport.indexJson(
            Triple("HP", "LaserJet Pro M404", "HP LaserJet Pro M404n"), Triple("Epson", "XP-4100 Series", ""),
            Triple("Ricoh", "Twin 100", ""), Triple("Ricoh", "Twin-100 Series", "")
        )
    )!!

    private fun m(tier: CatalogTier, make: String, model: String) = index.match(listOf(CatalogIdentityInput(tier, make, model)))

    @Test fun exactModelNameMatchesCaseAndPunctuationInsensitive() {
        val r = m(CatalogTier.DEVICE_ID, "epson", "xp 4100") as CatalogMatch.Single
        assertEquals("epson-xp-4100-series", r.entry.id)
    }

    @Test fun mdlColumnMatchesWithMakeInTheString() {
        val r = m(CatalogTier.DEVICE_ID, "Hewlett-Packard", "HP LaserJet Pro M404n") as CatalogMatch.Single
        assertEquals("hp-laserjet-pro-m404", r.entry.id)
    }

    @Test fun makeIsReadFromTheModelPrefixWhenNotGiven() {
        val r = m(CatalogTier.DNS_SD_TXT, "", "Epson XP-4100 Series") as CatalogMatch.Single
        assertEquals("epson-xp-4100-series", r.entry.id)
    }

    @Test fun nearMissIsNoMatchNeverAGuess() {
        assertEquals(CatalogMatch.None, m(CatalogTier.DEVICE_ID, "Epson", "XP-4105"))
        assertEquals(CatalogMatch.None, m(CatalogTier.DEVICE_ID, "Epson", "XP-410"))
        assertEquals(CatalogMatch.None, m(CatalogTier.DEVICE_ID, "Epson", "XP-4100 Pro Max"))
    }

    @Test fun wrongMakeIsNoMatch() {
        assertEquals(CatalogMatch.None, m(CatalogTier.DEVICE_ID, "Canon", "XP-4100"))
    }

    @Test fun sharedKeyIsAmbiguousAndGivesNoProfile() {
        val r = m(CatalogTier.DEVICE_ID, "Ricoh", "Twin 100")
        assertTrue(r is CatalogMatch.Ambiguous && r.count == 2)
    }

    @Test fun inputsThatDisagreeAreAConflict() {
        val r = index.match(listOf(
            CatalogIdentityInput(CatalogTier.DEVICE_ID, "Epson", "XP-4100"),
            CatalogIdentityInput(CatalogTier.DEVICE_REPORTED_MODEL, "HP", "LaserJet Pro M404")
        ))
        assertEquals(CatalogMatch.Conflict, r)
    }

    @Test fun agreeingInputsAreOneMatchAtTheStrongestTier() {
        val r = index.match(listOf(
            CatalogIdentityInput(CatalogTier.DEVICE_REPORTED_MODEL, "", "Epson XP-4100"),
            CatalogIdentityInput(CatalogTier.DNS_SD_TXT, "Epson", "XP-4100 Series")
        )) as CatalogMatch.Single
        assertEquals(CatalogTier.DNS_SD_TXT, r.tier)
    }

    @Test fun blankAndEmptyInputsMatchNothing() {
        assertEquals(CatalogMatch.None, index.match(emptyList()))
        assertEquals(CatalogMatch.None, m(CatalogTier.DEVICE_ID, "", ""))
        assertNull(CatalogIndex.parse("not json"))
        assertNull(CatalogIndex.parse("""{"v":2,"makes":[],"entries":""}"""))
    }
}
