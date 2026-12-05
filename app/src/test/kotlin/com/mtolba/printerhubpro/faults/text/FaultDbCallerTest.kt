package com.mtolba.printerhubpro.faults.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The three decisions the caller makes before anything is written or shown. */
class FaultDbCallerTest {

    private val families = setOf(
        "brother-mfc-l2710dw",
        "brother-hl-l2350dw",
        "canon-ir-2425",
        "canon-pixma-g3410",
        "epson-ecotank-l3250",
        "epson-l3110",
        "hp-laserjet-pro-m404dn",
        "hp-officejet-pro-9020",
        "lexmark-ms421dn",
        "xerox-workcentre-6515",
        "zebra-zd420",
    )

    private val records = FaultKeyFixtures.ALL.map { key ->
        FaultDbRecord(
            key = key,
            meaningEn = "meaning ${key.recordIndex}",
            meaningAr = "معنى ${key.recordIndex}",
            stepsEn = listOf("step ${key.recordIndex}"),
            stepsAr = listOf("خطوة ${key.recordIndex}"),
            appAction = "guide_fix",
            sourceUrl = "https://example.invalid/${key.recordIndex}",
        )
    }

    // ---- the family ----

    @Test
    fun theReportedBrandAndModelNameTheFamily() {
        assertEquals("brother-mfc-l2710dw", FaultFamily.of("Brother", "MFC-L2710DW", families))
        assertEquals("zebra-zd420", FaultFamily.of("Zebra", "ZD420", families))
        assertEquals("hp-laserjet-pro-m404dn", FaultFamily.of("HP", "LaserJet Pro M404dn", families))
        assertEquals("epson-ecotank-l3250", FaultFamily.of("Epson", "EcoTank L3250", families))
        assertEquals("canon-ir-2425", FaultFamily.of("Canon", "iR 2425", families))
    }

    @Test
    fun aModelWithoutItsBrandIsNotAFamily() {
        assertNull(FaultFamily.of("", "HL-L2350DW", families))
        assertNull(FaultFamily.of(null, "MFC-L2710DW", families))
    }

    @Test
    fun aNearMissIsNotAFamily() {
        // The database says canon-ir-2425; the device says iR2425. No match, so the brain answers.
        assertNull(FaultFamily.of("Canon", "iR2425", families))
        assertNull(FaultFamily.of("Brother", "MFC-L2710", families))
        assertNull(FaultFamily.of("Brother", "DCP-L2550DW", families))
    }

    @Test
    fun nothingReportedIsNoFamily() {
        assertNull(FaultFamily.of(null, null, families))
        assertNull(FaultFamily.of("   ", "  ", families))
        assertNull(FaultFamily.slug(""))
        assertNull(FaultFamily.slug("   "))
    }

    @Test
    fun theSlugIsOneFormOfTheName() {
        assertEquals("mfc-l2710dw", FaultFamily.slug("  MFC--L2710DW  "))
        assertEquals("workcentre-6515", FaultFamily.slug("WorkCentre 6515"))
        assertEquals("l3250", FaultFamily.slug("L3250"))
    }

    // ---- the lookup ----

    @Test
    fun theTextResolvesToTheRecordInThatFamily() {
        val answer = FaultDbLookup.resolve("brother-mfc-l2710dw", "Jam Tray", records)
        assertNotNull(answer)
        assertEquals(1, answer!!.record.recordIndex)
        assertEquals("brother|brother-mfc-l2710dw|display_message|Jam Tray", answer.recordRef)
        assertEquals("meaning 1", answer.record.meaningEn)
    }

    @Test
    fun theSameTextInAnotherFamilyResolvesToNothing() {
        assertNull(FaultDbLookup.resolve("hp-laserjet-pro-m404dn", "Jam Tray", records))
        assertNull(FaultDbLookup.resolve(null, "Jam Tray", records))
    }

    @Test
    fun aLightPatternIsNotResolvedFromText() {
        assertNull(FaultDbLookup.resolve("epson-ecotank-l3250", "ink on paper flashing", records))
    }

    @Test
    fun anEmptyDatabaseResolvesToNothing() {
        assertNull(FaultDbLookup.resolve("brother-mfc-l2710dw", "Jam Tray", emptyList()))
    }

    // ---- the write ----

    @Test
    fun aResolvedReadingKeysOnTheRecord() {
        val answer = FaultDbLookup.resolve("brother-mfc-l2710dw", "Jam Tray", records)!!
        val draft = FaultEventDraft.of(
            printerId = "p1",
            family = "brother-mfc-l2710dw",
            vendor = "brother",
            text = "Jam Tray",
            answer = answer,
            now = 1_700_000_000_000L,
        )
        assertNotNull(draft)
        assertEquals("db|brother|brother-mfc-l2710dw|display_message|Jam Tray", draft!!.faultKey)
        assertEquals("brother|brother-mfc-l2710dw|display_message|Jam Tray", draft.dbRecordRef)
        assertEquals("guide_fix", draft.appAction)
        assertEquals("error_raised", draft.alertKind)
        assertEquals("ipp_state_reasons", draft.signalSource)
        assertEquals("db_steps", draft.stage)
        assertEquals(1_700_000_000_000L, draft.detectedAt)
        assertTrue(draft.snapshotJson.contains("\"resolved\":\"true\""))
    }

    @Test
    fun anUnresolvedReadingStillRecordsThatThePathRan() {
        val draft = FaultEventDraft.of(
            printerId = "p1",
            family = "brother-mfc-l2710dw",
            vendor = "brother",
            text = "Toner Missing",
            answer = null,
            now = 5L,
        )
        assertNotNull(draft)
        assertTrue(draft!!.faultKey.startsWith("nomatch|brother-mfc-l2710dw|"))
        assertNull(draft.dbRecordRef)
        assertNull(draft.appAction)
        assertEquals("db_steps", draft.stage)
        assertTrue(draft.snapshotJson.contains("\"resolved\":\"false\""))
    }

    @Test
    fun theSameUnresolvedTextOnTheSamePrinterKeepsOneKey() {
        val first = FaultEventDraft.of("p1", "brother-mfc-l2710dw", "brother", "Toner Missing", null, 1L)!!
        val second = FaultEventDraft.of("p1", "brother-mfc-l2710dw", "brother", " toner   missing ", null, 2L)!!
        val other = FaultEventDraft.of("p1", "brother-mfc-l2710dw", "brother", "Drum End Soon", null, 3L)!!
        assertEquals(first.faultKey, second.faultKey)
        assertTrue(first.faultKey != other.faultKey)
    }

    @Test
    fun thereIsNothingToRecordWithoutText() {
        assertNull(FaultEventDraft.of("p1", "brother-mfc-l2710dw", "brother", "", null, 1L))
        assertNull(FaultEventDraft.of("p1", "brother-mfc-l2710dw", "brother", "   \n\t", null, 1L))
    }

    @Test
    fun theSnapshotIsJsonAndCarriesNoUserData() {
        val draft = FaultEventDraft.of(
            printerId = "p1",
            family = "xerox-workcentre-6515",
            vendor = "xerox",
            text = "He said \"Out of paper\"\nplease",
            answer = null,
            now = 1L,
        )!!
        assertTrue(draft.snapshotJson.contains("\\\"Out of paper\\\""))
        assertTrue(draft.snapshotJson.contains("\\n"))
        assertTrue(draft.snapshotJson.startsWith("{"))
        assertTrue(draft.snapshotJson.endsWith("}"))
        assertTrue(draft.snapshotJson.contains("\"family\":\"xerox-workcentre-6515\""))
    }

    @Test
    fun theHashIsStableAndDistinct() {
        assertEquals(FaultEventDraft.hash("JAM TRAY"), FaultEventDraft.hash("JAM TRAY"))
        assertTrue(FaultEventDraft.hash("JAM TRAY") != FaultEventDraft.hash("JAM REAR"))
        assertTrue(FaultEventDraft.hash("").isNotEmpty())
    }
}
