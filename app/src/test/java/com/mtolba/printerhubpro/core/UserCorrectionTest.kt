package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.24: a correction the user makes is kept, shown with its date, and raises confidence
 * on later scans. 51.26: it describes one saved printer, never a general truth.
 */
class UserCorrectionTest {

    private val at = 1_764_000_000_000L

    private fun candidateVerdict(): FingerprintVerdict = DiscoveryFingerprint.evaluate(
        FingerprintSignals(
            ip = "192.168.1.42",
            observedAtMs = at,
            openPorts = listOf(9100),
            ssdpDeviceType = "urn:schemas-upnp-org:device:Printer:1",
            ssdpManufacturer = "Brother",
            ssdpModelName = "Brother HL-L2350DW"
        )
    )

    @Test
    fun theThreeLabelsMapToTheThreeBands() {
        assertEquals(DeviceBand.CONFIRMED_PRINTER, DiscoveryFingerprint.correctionBand("طابعة مؤكدة"))
        assertEquals(DeviceBand.PRINTER_CANDIDATE, DiscoveryFingerprint.correctionBand("جهاز محتمل"))
        assertEquals(DeviceBand.UNKNOWN_DEVICE, DiscoveryFingerprint.correctionBand("جهاز غير معروف"))
        assertNull(DiscoveryFingerprint.correctionBand(""))
        assertNull(DiscoveryFingerprint.correctionBand("printer"))
    }

    @Test
    fun aCorrectionToConfirmedRaisesTheBandAndTheScore() {
        val before = candidateVerdict()
        val after = DiscoveryFingerprint.applyUserCorrection(
            before,
            UserCorrection("طابعة مؤكدة", at)
        )
        assertEquals(DeviceBand.CONFIRMED_PRINTER, after.band)
        assertTrue(after.confidence >= DiscoveryFingerprint.CONFIRMED_THRESHOLD)
        assertTrue(after.isConfirmedPrinter)
        assertTrue(after.mayBeOfferedForPrinting)
    }

    @Test
    fun theCorrectionIsItsOwnEvidenceLineWithItsDate() {
        val after = DiscoveryFingerprint.applyUserCorrection(
            candidateVerdict(),
            UserCorrection("طابعة مؤكدة", at)
        )
        val correction = after.evidence.filter { it.layer == FingerprintLayer.USER_CORRECTION }
        assertEquals(1, correction.size)
        assertEquals(at, correction.first().observedAtMs)
        assertEquals("51.24", correction.first().layer.specRow)
        assertTrue(correction.first().claim.contains("طابعة مؤكدة"))
        // The signals that were already collected stay exactly as they were.
        assertEquals(candidateVerdict().evidence.size + 1, after.evidence.size)
    }

    @Test
    fun aCorrectionToUnknownDropsTheScoreBelowTheCandidateLine() {
        val after = DiscoveryFingerprint.applyUserCorrection(
            candidateVerdict(),
            UserCorrection("جهاز غير معروف", at)
        )
        assertEquals(DeviceBand.UNKNOWN_DEVICE, after.band)
        assertTrue(after.confidence < DiscoveryFingerprint.CANDIDATE_THRESHOLD)
        assertFalse(after.mayBeOfferedForPrinting)
    }

    @Test
    fun aCandidateCorrectionNeverReachesTheConfirmedLine() {
        val after = DiscoveryFingerprint.applyUserCorrection(
            candidateVerdict(),
            UserCorrection("جهاز محتمل", at)
        )
        assertEquals(DeviceBand.PRINTER_CANDIDATE, after.band)
        assertTrue(after.confidence < DiscoveryFingerprint.CONFIRMED_THRESHOLD)
        assertTrue(after.needsActiveVerification)
    }

    @Test
    fun textThatIsNotOneOfTheThreeLabelsChangesNothing() {
        val before = candidateVerdict()
        val after = DiscoveryFingerprint.applyUserCorrection(before, UserCorrection("طابعة", at))
        assertEquals(before, after)
        assertFalse(UserCorrection("طابعة", at).isValid)
        assertTrue(UserCorrection("طابعة مؤكدة", at).isValid)
    }

    @Test
    fun theSummaryLineCarriesTheLabelAndTheDate() {
        val line = DiscoveryFingerprint.correctionSummaryLine(UserCorrection("طابعة مؤكدة", at))
        assertTrue(line.contains("طابعة مؤكدة"))
        assertTrue(line.contains("2025-11-24"))
        assertEquals("", DiscoveryFingerprint.correctionSummaryLine(UserCorrection("", 0L)))
    }
}
