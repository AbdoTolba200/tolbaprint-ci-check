package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * enrich itself, not a copy of its first three lines: the resolver is built with the cache and the online lookup
 * supplied, so these tests run the real enrich with no Context and no network. The local path is all they exercise:
 * the exact matcher, then the clear, then a cache miss and an online lookup that finds nothing.
 *
 * The catalog is the bundled asset, parsed with PrinterKnowledgeCatalog.fromJson.
 */
class StaleCatalogClaimsTest {
    private val cat = PrinterKnowledgeCatalog.fromJson(
        listOf("src/main/assets/catalog/printer_catalog.json", "app/src/main/assets/catalog/printer_catalog.json")
            .map(::File).first { it.exists() }.readText()
    )

    private fun entry(name: String) = cat.allModels().first { it.canonicalName == name }

    /** The real enrich: no cache, and an online lookup that returns nothing. */
    private fun enrich(row: PrinterDevice): PrinterDevice =
        runBlocking { OnlinePrinterIdentityResolver(cat, null, { null }).enrich(row) }

    /** enrich stamps catalogResolvedAt with the clock; every other field is what the test is about. */
    private fun withoutStamp(row: PrinterDevice) = row.copy(catalogResolvedAt = 0L)

    /** What the old fuzzy matcher saved for an HP Smart Tank 7301: the LaserJet M404dn's claims, labelled EXACT_MODEL. */
    private fun wrongRow() = applyLocalCatalogEntry(
        PrinterDevice(
            name = "HP Smart Tank 7301",
            ip = "10.0.0.7",
            brandHint = "HP",
            modelHint = "HP Smart Tank 7301",
            vendorProfile = "Unknown"
        ),
        entry("HP LaserJet Pro M404dn"), 1000L
    )

    /**
     * The old write appended its notes to the stored joined string (listOf(existing, new).distinct() compares whole
     * strings, not segments), so compatibilityNotes grew on every enrich. Enriching the same printer twice must leave
     * the notes exactly as the first pass wrote them.
     */
    @Test fun enrichingTheSameMatchedPrinterTwiceLeavesItsNotesIdentical() {
        val row = PrinterDevice(name = "Office", ip = "10.0.0.8", brandHint = "HP", modelHint = "HP LaserJet Pro M404dn")
        val once = enrich(row)
        val twice = enrich(once)
        assertEquals(once.compatibilityNotes, twice.compatibilityNotes)
        assertEquals(once.smartRecommendation, twice.smartRecommendation)
        assertEquals("HP LaserJet Pro M404dn", twice.catalogModelName)
        assertTrue(once.compatibilityNotes.contains(LOCAL_CATALOG_SOURCE_NOTE))
    }

    /**
     * The score is the catalog's claim and is withdrawn with the rest of it. deviceKind is not: applyLocalCatalogEntry
     * only writes it when the stored kind looks unknown, and that guard compares against a mojibake literal the entity's
     * Arabic default never contains, so the catalog has never written the kind and there is nothing here to take back.
     */
    @Test fun theClearResetsTheScoreAndLeavesTheDeviceKindThePrinterHas() {
        val before = wrongRow()
        assertEquals("the catalog raised the score to 92", 92, before.compatibilityScore)
        assertEquals("the catalog never writes the kind", unknownKind(), before.deviceKind)
        val after = enrich(before)
        assertEquals("the score was the catalog's claim, so it is unknown, not 92", 0, after.compatibilityScore)
        assertEquals("the kind was never the catalog's, so the row keeps it", before.deviceKind, after.deviceKind)
    }

    private fun unknownKind() = PrinterDevice(name = "", ip = "").deviceKind

    /**
     * The case the clear exists for: an HP Smart Tank 7301 whose stored row says it is a LaserJet M404dn, labelled
     * EXACT_MODEL with the M404dn's links and image hint. The exact matcher finds nothing for 7301 (the catalog has no
     * such model), and nothing may label the row afterwards.
     */
    @Test fun aSmartTankStoredAsAnM404dnComesBackWithNoCatalogClaims() {
        val before = wrongRow()
        assertEquals("HP LaserJet Pro M404dn", before.catalogModelName)
        assertEquals("EXACT_MODEL", before.catalogSource)
        assertTrue(before.compatibilityNotes.contains(LOCAL_CATALOG_SOURCE_NOTE))

        val after = enrich(before)

        assertEquals("no catalog name", "", after.catalogModelName)
        assertEquals("no product link", "", after.catalogProductUrl)
        assertEquals("no driver link", "", after.catalogDriverUrl)
        assertEquals("no image url", "", after.catalogImageUrl)
        assertEquals("no image hint", "", after.deviceImageHint)
        assertEquals("no label", UNRESOLVED_SOURCE, after.catalogSource)
        assertFalse("EXACT_MODEL", after.compatibilityNotes.contains("EXACT_MODEL"))
        assertFalse("FAMILY_MATCH", after.compatibilityNotes.contains("FAMILY_MATCH"))
        assertFalse("VENDOR_CLASS_MATCH", after.compatibilityNotes.contains("VENDOR_CLASS_MATCH"))
        assertFalse("LOCAL_FALLBACK", after.compatibilityNotes.contains("LOCAL_FALLBACK"))
        assertFalse("LOCAL_CATALOG", after.compatibilityNotes.contains(LOCAL_CATALOG_SOURCE_NOTE))
        assertFalse("the catalog note", after.smartRecommendation.contains(LOCAL_CATALOG_MATCH_NOTE))
        assertNotEquals("the catalog's 92", 92, after.compatibilityScore)
        assertEquals("the printer's own reported model is untouched", "HP Smart Tank 7301", after.modelHint)
        assertTrue("savePrinter has to see that the blanks are deliberate", after.catalogClaimsCleared)
    }

    /**
     * savePrinter fills a blank incoming field from the stored row. For a cleared row that would put the stale name,
     * links and hint straight back, so the merge has to take the cleared values as they are - and keep doing the old
     * thing for every row that was not cleared.
     */
    @Test fun theSaveMergeKeepsAClearedRowClearAndStillInheritsForAnUnmarkedRow() {
        val stored = wrongRow()
        val cleared = enrich(stored)

        val merged = mergeCatalogClaims(cleared, stored, cleared.catalogClaimsCleared, { "notes" }, { "recommendation" })
        assertEquals("", merged.catalogModelName)
        assertEquals("", merged.catalogImageUrl)
        assertEquals("", merged.catalogProductUrl)
        assertEquals("", merged.catalogDriverUrl)
        assertEquals("", merged.deviceImageHint)
        assertEquals(UNRESOLVED_SOURCE, merged.catalogSource)
        assertEquals(0L, merged.catalogResolvedAt)
        assertFalse(merged.compatibilityNotes.contains(LOCAL_CATALOG_SOURCE_NOTE))

        // A discovery row is not marked: the stored catalog values still fill it in, as they always did.
        val discovered = PrinterDevice(name = "HP Smart Tank 7301", ip = "10.0.0.7")
        val inherited = mergeCatalogClaims(discovered, stored, discovered.catalogClaimsCleared, { "notes" }, { "recommendation" })
        assertEquals("HP LaserJet Pro M404dn", inherited.catalogModelName)
        assertEquals(entry("HP LaserJet Pro M404dn").imageHint, inherited.deviceImageHint)
        assertEquals(1000L, inherited.catalogResolvedAt)
    }

    /**
     * PrinterProfileEngine writes the score it computed into smartRecommendation ("Confidence: 70%") before enrich
     * runs. The clear sets the score field to 0, so the note goes in the same pass: one row, one answer, and the note
     * is the copy a person reads.
     */
    @Test fun theClearTakesTheConfidenceNoteWithTheScore() {
        val scored = wrongRow().copy(
            smartRecommendation = mergeNoteSegments(wrongRow().smartRecommendation, "Confidence: 70%")
        )
        assertTrue(scored.smartRecommendation.contains("Confidence: 70%"))
        val after = enrich(scored)
        assertEquals(0, after.compatibilityScore)
        assertFalse("one row, one answer", after.smartRecommendation.contains("Confidence:"))
    }

    @Test fun aStoredCorrectExactRowComesBackWithTheSameValues() {
        val row0 = applyLocalCatalogEntry(
            PrinterDevice(name = "Office", ip = "10.0.0.8", brandHint = "HP", modelHint = "HP LaserJet Pro M404dn"),
            entry("HP LaserJet Pro M404dn"), 1000L
        )
        assertEquals(withoutStamp(row0), withoutStamp(enrich(row0)))
    }

    @Test fun aCorrectRowStillComesBackWhenTheNameHasNoiseWords() {
        val row0 = applyLocalCatalogEntry(
            PrinterDevice(
                name = "HP LaserJet Pro M404dn Network Printer",
                ip = "10.0.0.9",
                brandHint = "HP",
                modelHint = "HP LaserJet Pro M404dn Series"
            ),
            entry("HP LaserJet Pro M404dn"), 1000L
        )
        assertEquals(withoutStamp(row0), withoutStamp(enrich(row0)))
    }

    @Test fun aRowThatWasRightOnlyBecauseOfFuzzyMatchingIsClearedForOneCycle() {
        // modelHint is a vague "LaserJet": the old matcher said M404dn and may have been right; the exact one cannot know.
        val row0 = applyLocalCatalogEntry(
            PrinterDevice(name = "Office LaserJet", ip = "10.0.0.10", brandHint = "HP", modelHint = "LaserJet"),
            entry("HP LaserJet Pro M404dn"), 1000L
        )
        assertEquals("", enrich(row0).catalogModelName)
    }

    @Test fun anOnlineDerivedExactRowIsLeftAlone() {
        val online = PrinterDevice(
            name = "X", ip = "1", catalogModelName = "Some Model", catalogSource = "EXACT_MODEL",
            catalogProductUrl = "https://v.example/p",
            compatibilityNotes = "Catalog source: ONLINE | Catalog match type: EXACT_MODEL"
        )
        assertEquals(withoutStamp(online), withoutStamp(enrich(online)))
    }

    @Test fun vendorProfileIsResetOnlyWhenItCameFromTheStaleEntryAndNotFromTheBrand() {
        val fromEntry = enrich(wrongRow().copy(brandHint = ""))
        assertEquals("\u0639\u0627\u0645", fromEntry.vendorProfile)
        val own = enrich(wrongRow())
        assertEquals("HP", own.vendorProfile)
    }

    /**
     * The cache and online exits hand back a copy of the cleared row, and a data class copy() does not carry
     * catalogClaimsCleared. The resolver re-applies the mark, so the save that follows still knows the blanks are
     * deliberate instead of inheriting the stored name and hint back.
     */
    @Test fun theOnlineExitStillHandsTheClearToTheSave() {
        val stored = wrongRow()
        val online = ResolvedCatalogEntry(
            canonicalModel = "HP Smart Tank 7301",
            imageHint = "",
            imageUrl = "",
            productUrl = "",
            driverUrl = "",
            source = "ONLINE",
            confidence = 95,
            vendorProfile = "HP",
            notes = ""
        )
        val after = runBlocking { OnlinePrinterIdentityResolver(cat, null, { online }).enrich(stored) }
        assertEquals("the online name wins", "HP Smart Tank 7301", after.catalogModelName)
        assertTrue("the row still marks the withdrawn claim", after.catalogClaimsCleared)
        val merged = mergeCatalogClaims(after, stored, after.catalogClaimsCleared, { "notes" }, { "recommendation" })
        assertEquals("the save does not inherit the stored name", after.catalogModelName, merged.catalogModelName)
        assertEquals("nor the stored image hint", after.deviceImageHint, merged.deviceImageHint)
        assertFalse("nor the local-catalog note", merged.compatibilityNotes.contains(LOCAL_CATALOG_SOURCE_NOTE))
    }
}
