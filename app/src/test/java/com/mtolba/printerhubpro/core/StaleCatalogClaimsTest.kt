package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * enrich's local step, on the real bundled catalog: the exact matcher, else clear the stored local-catalog claims.
 * `step` repeats the three lines at the top of OnlinePrinterIdentityResolver.enrich. enrich itself needs Context and
 * the network and is NOT run here. Written, not run under Gradle.
 */
class StaleCatalogClaimsTest {
    private val cat = PrinterKnowledgeCatalog.fromJson(
        listOf("src/main/assets/catalog/printer_catalog.json", "app/src/main/assets/catalog/printer_catalog.json")
            .map(::File).first { it.exists() }.readText()
    )
    /**
     * applyLocalCatalogEntry appends its notes to the stored joined string on every call (listOf(existing, ...).distinct()
     * compares whole strings, not segments), so compatibilityNotes grows on every enrich. That is the old behaviour and is
     * moved unchanged; segments are compared as sets so this test is about the clear, not that growth.
     */
    private fun norm(p: PrinterDevice) = p.copy(
        compatibilityNotes = p.compatibilityNotes.split(" | ").distinct().sorted().joinToString(" | "),
        smartRecommendation = p.smartRecommendation.split(" | ").distinct().sorted().joinToString(" | ")
    )

    @Test fun notesGrowOnEveryLocalMatchWhichIsTheExistingBehaviour() {
        val row0 = applyLocalCatalogEntry(PrinterDevice(name = "Office", ip = "1", modelHint = "HP LaserJet Pro M404dn"), entry("HP LaserJet Pro M404dn"), 1L)
        val row1 = applyLocalCatalogEntry(row0, entry("HP LaserJet Pro M404dn"), 2L)
        assertTrue(row1.compatibilityNotes.length > row0.compatibilityNotes.length)
    }

    private fun entry(name: String) = cat.allModels().first { it.canonicalName == name }

    private fun step(row: PrinterDevice, now: Long = 2000L): PrinterDevice {
        val matched = row.copy(catalogResolvedAt = now)
        cat.bestModelMatch(matched)?.let { return applyLocalCatalogEntry(matched, it, now) }
        return clearStaleLocalCatalogClaims(matched, cat.allModels().firstOrNull { it.canonicalName == matched.catalogModelName })
    }

    /** What the old fuzzy matcher saved for an HP Smart Tank 7301: the LaserJet M404dn's claims, labelled EXACT_MODEL. */
    private fun wrongRow() = applyLocalCatalogEntry(
        PrinterDevice(name = "HP Smart Tank 7301", ip = "10.0.0.7", brandHint = "HP", modelHint = "HP Smart Tank 7301", vendorProfile = "Unknown"),
        entry("HP LaserJet Pro M404dn"), 1000L
    )

    @Test fun theStoredWrongRowIsClearedTogetherWithItsLabel() {
        val before = wrongRow()
        assertEquals("HP LaserJet Pro M404dn", before.catalogModelName); assertEquals("EXACT_MODEL", before.catalogSource)
        val after = step(before)
        assertEquals("", after.catalogModelName); assertEquals("", after.catalogProductUrl)
        assertEquals("", after.catalogDriverUrl); assertEquals("", after.catalogImageUrl); assertEquals("", after.deviceImageHint)
        assertEquals("a cleared row must not keep the label", "UNRESOLVED", after.catalogSource)
        assertFalse(after.compatibilityNotes.contains("EXACT_MODEL")); assertFalse(after.compatibilityNotes.contains("LOCAL_CATALOG"))
        assertFalse(after.smartRecommendation.contains(LOCAL_CATALOG_MATCH_NOTE))
        assertEquals("the printer's own reported model is untouched", "HP Smart Tank 7301", after.modelHint)
        assertFalse(hasLocalCatalogClaims(after))
    }

    @Test fun aStoredCorrectExactRowComesBackWithTheSameValues() {
        val row0 = applyLocalCatalogEntry(
            PrinterDevice(name = "Office", ip = "10.0.0.8", brandHint = "HP", modelHint = "HP LaserJet Pro M404dn"),
            entry("HP LaserJet Pro M404dn"), 1000L
        )
        val after = step(row0)
        assertEquals(norm(row0.copy(catalogResolvedAt = 2000L)), norm(after))
    }

    @Test fun aCorrectRowStillComesBackWhenTheNameHasNoiseWords() {
        val row0 = applyLocalCatalogEntry(
            PrinterDevice(name = "HP LaserJet Pro M404dn Network Printer", ip = "10.0.0.9", brandHint = "HP", modelHint = "HP LaserJet Pro M404dn Series"),
            entry("HP LaserJet Pro M404dn"), 1000L
        )
        assertEquals(norm(row0.copy(catalogResolvedAt = 2000L)), norm(step(row0)))
    }

    @Test fun theCostARowThatWasRightOnlyBecauseOfFuzzyMatchingIsClearedForOneCycle() {
        // modelHint is a vague "LaserJet": the old matcher said M404dn and may have been right; the exact one cannot know.
        val row0 = applyLocalCatalogEntry(
            PrinterDevice(name = "Office LaserJet", ip = "10.0.0.10", brandHint = "HP", modelHint = "LaserJet"),
            entry("HP LaserJet Pro M404dn"), 1000L
        )
        assertEquals("", step(row0).catalogModelName)
    }

    @Test fun anOnlineDerivedExactRowIsLeftAlone() {
        val online = PrinterDevice(name = "X", ip = "1", catalogModelName = "Some Model", catalogSource = "EXACT_MODEL",
            catalogProductUrl = "https://v.example/p", compatibilityNotes = "Catalog source: ONLINE | Catalog match type: EXACT_MODEL")
        assertEquals(online.copy(catalogResolvedAt = 2000L), step(online))
    }

    @Test fun vendorProfileIsResetOnlyWhenItCameFromTheStaleEntryAndNotFromTheBrand() {
        val fromEntry = step(wrongRow().copy(brandHint = ""))
        assertEquals("\u0639\u0627\u0645", fromEntry.vendorProfile)
        val own = step(wrongRow())
        assertEquals("HP", own.vendorProfile)
    }
}
