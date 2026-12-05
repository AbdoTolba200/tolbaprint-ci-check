package com.mtolba.printerhubpro.faults.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The extractor against the real database keys. Every expectation below is a record index in
 * error_code_db-bf03d4b2.json, so a failure names the exact record that was read wrongly.
 */
class FaultTextExtractorTest {

    private val db = FaultKeyFixtures.ALL

    private fun read(family: String?, text: String): FaultTextMatch? =
        FaultTextExtractor.extract(family, text, db)

    private fun index(family: String, text: String): Int? = read(family, text)?.recordIndex

    @Test
    fun readsTheDisplayMessageOnTheScreen() {
        val match = read("brother-mfc-l2710dw", "Jam Tray")
        assertNotNull(match)
        assertEquals(1, match!!.recordIndex)
        assertEquals("Jam Tray", match.recordKey)
        assertEquals(FaultTextBasis.DISPLAY_MESSAGE, match.basis)
    }

    @Test
    fun toleratesTheCaseAndSpacingAnOcrPassGives() {
        val match = read("brother-mfc-l2710dw", "  jAm   tRaY \n")
        assertNotNull(match)
        assertEquals(1, match!!.recordIndex)
        assertEquals("JAM TRAY", match.matchedText)
    }

    @Test
    fun theKeyWithMoreWordsWins() {
        assertEquals(25, index("brother-hl-l2350dw", "No Paper T1"))
        assertEquals(24, index("brother-hl-l2350dw", "No Paper"))
    }

    @Test
    fun readsAPrintedCodeThroughTheVendorsOwnWildcard() {
        val match = read("hp-laserjet-pro-m404dn", "13.02.4A")
        assertNotNull(match)
        assertEquals(112, match!!.recordIndex)
        assertEquals(FaultTextBasis.ERROR_CODE, match.basis)
    }

    @Test
    fun anIncompleteCodeIsNotAMatch() {
        assertNull(read("hp-laserjet-pro-m404dn", "13.02"))
    }

    @Test
    fun readsARecordWhoseKeyMixesACodeAndWords() {
        assertEquals(121, index("hp-officejet-pro-9020", "71.A2.7F"))
        val words = read("hp-officejet-pro-9020", "Load Paper in Tray")
        assertNotNull(words)
        assertEquals(121, words!!.recordIndex)
        assertEquals(FaultTextBasis.DISPLAY_MESSAGE, words.basis)
    }

    @Test
    fun readsACodeThatStartsWithAHash() {
        assertEquals(90, index("canon-ir-2425", "#009"))
    }

    @Test
    fun readsOneAlternativeOfACompositeKey() {
        val match = read("canon-pixma-g3410", "P05")
        assertNotNull(match)
        assertEquals(87, match!!.recordIndex)
        assertEquals("P05", match.alternative)
    }

    @Test
    fun readsTheBrotherPlaceholderInBothFamilies() {
        assertEquals(15, index("brother-mfc-l2710dw", "Print Unable 3F"))
        assertEquals(41, index("brother-hl-l2350dw", "Print Unable 3F"))
    }

    @Test
    fun readsZebraAndXeroxMessages() {
        assertEquals(136, index("zebra-zd420", "Media Out"))
        assertEquals(132, index("xerox-workcentre-6515", "Out of paper"))
    }

    @Test
    fun aMessageTheDatabaseDoesNotHoldGivesNothing() {
        assertNull(read("brother-mfc-l2710dw", "Toner Missing"))
        assertNull(read("brother-mfc-l2710dw", "hello"))
        assertNull(read("zebra-zd420", "Ribbon Jam"))
    }

    @Test
    fun aCodeFromAnotherFamilyIsNotAMatch() {
        assertNull(read("hp-laserjet-pro-m404dn", "E02"))
        assertNull(read("hp-laserjet-pro-m404dn", "#009"))
        assertNull(read("brother-hl-l2350dw", "13.02.4A"))
    }

    @Test
    fun aLightPatternIsNotTextAndGivesNothing() {
        assertNull(read("epson-ecotank-l3250", "ink on paper flashing"))
        assertNull(read("epson-l3110", "all lights flashing"))
        assertNull(read("lexmark-ms421dn", "indicator light red"))
    }

    @Test
    fun anUnknownFamilyGivesNothing() {
        assertNull(read(null, "No Paper"))
        assertNull(read("", "No Paper"))
        assertNull(read("   ", "No Paper"))
        assertNull(read("brother-hl-9999dw", "No Paper"))
    }

    @Test
    fun thePunctuationInTheKeyIsPartOfTheKey() {
        assertEquals(13, index("brother-mfc-l2710dw", "Drum End Soon"))
        assertEquals(12, index("brother-mfc-l2710dw", "DRUM!"))
    }

    @Test
    fun aHyphenToleratesTheSpaceOcrDrops() {
        assertEquals(51, index("brother-hl-l2350dw", "2 sided disabled"))
        assertEquals(51, index("brother-hl-l2350dw", "2-sided Disabled"))
    }

    @Test
    fun aLexmarkKeyIsNotWidenedToCoverOtherTrays() {
        assertEquals(127, index("lexmark-ms421dn", "Paper jam in trays"))
        assertNull(read("lexmark-ms421dn", "paper jam in tray 2"))
    }

    @Test
    fun theMoreSpecificLexmarkKeyWins() {
        assertEquals(124, index("lexmark-ms421dn", "Paper jam in the rear door"))
        assertEquals(123, index("lexmark-ms421dn", "Paper jam in door A"))
    }

    @Test
    fun theCodeHasToStandOnItsOwn() {
        assertNull(read("hp-laserjet-pro-m404dn", "113.02.4A"))
        assertNull(read("hp-laserjet-pro-m404dn", "M13.02.4A"))
        assertNull(read("brother-mfc-l2710dw", "NOPAPERLESS"))
    }

    @Test
    fun emptyTextGivesNothing() {
        assertNull(read("brother-mfc-l2710dw", ""))
        assertNull(read("brother-mfc-l2710dw", "   \n\t "))
    }

    @Test
    fun theFamilyIsMatchedIgnoringCaseAndSpace() {
        assertEquals(1, index(" Brother-MFC-L2710DW ", "Jam Tray"))
    }

    @Test
    fun normalizeMakesOneFormOfTheText() {
        assertEquals(
            "NO PAPER - JAM",
            FaultTextExtractor.normalize("No\u00A0Paper \u2013 Jam\u200B"),
        )
        assertEquals("2-SIDED", FaultTextExtractor.normalize("2\u2011sided"))
        assertEquals("IT'S", FaultTextExtractor.normalize("It\u2019s"))
    }

    @Test
    fun theFixturesAreTheWholeDatabase() {
        assertEquals(145, db.size)
        assertEquals(76, db.count { it.kind == FaultKeyKind.DISPLAY_MESSAGE })
        assertEquals(49, db.count { it.kind == FaultKeyKind.PRINTED_ERROR_CODE })
        assertEquals(20, db.count { it.kind == FaultKeyKind.LIGHT_PATTERN })
        assertEquals((0 until 145).toList(), db.map { it.recordIndex })
    }

    @Test
    fun everyTextRecordIsFoundByItsOwnKey() {
        val readable = db.filter { it.kind != FaultKeyKind.LIGHT_PATTERN }
        assertEquals(125, readable.size)
        val missed = readable.mapNotNull { record ->
            val first = record.value.split(" / ").first().trim()
            val found = FaultTextExtractor.extract(record.family, first, db)
            if (found == null || found.recordIndex != record.recordIndex) {
                "${record.recordIndex} ${record.family} [${record.value}] -> ${found?.recordIndex}"
            } else {
                null
            }
        }
        assertTrue("records not found by their own key: $missed", missed.isEmpty())
    }
}
