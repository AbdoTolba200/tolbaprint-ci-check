package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

/**
 * 51.24: a correction the user makes by hand is saved on that one printer, is shown with
 * the date it was made, and raises the band on the next identification instead of being
 * overwritten by the machine verdict. 51.26: nothing here reads a shared store.
 */
class DiscoveryCorrectionTest {

    @Before
    fun fixTimeZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    // ---- what counts as a saved correction -------------------------------------------------

    @Test
    fun blankOverrideIsNotACorrection() {
        assertNull(DiscoveryFingerprint.storedCorrection("", 1_700_000_000_000L))
        assertNull(DiscoveryFingerprint.storedCorrection("   ", 1_700_000_000_000L))
    }

    @Test
    fun labelOutsideTheThreeBandsIsNotACorrection() {
        assertNull(DiscoveryFingerprint.storedCorrection("Network printer", 1_700_000_000_000L))
        assertNull(DiscoveryFingerprint.storedCorrection("طابعة", 1_700_000_000_000L))
    }

    @Test
    fun correctionWithoutATimeIsNotACorrection() {
        assertNull(DiscoveryFingerprint.storedCorrection("طابعة مؤكدة", 0L))
        assertNull(DiscoveryFingerprint.storedCorrection("طابعة مؤكدة", -5L))
    }

    @Test
    fun savedCorrectionKeepsItsBandAndTime() {
        val correction = DiscoveryFingerprint.storedCorrection("جهاز محتمل", 1_700_000_000_000L)
        assertNotNull(correction)
        assertEquals(DeviceBand.PRINTER_CANDIDATE, correction!!.band)
        assertEquals(1_700_000_000_000L, correction.correctedAtMs)
    }

    // ---- what the card shows ---------------------------------------------------------------

    @Test
    fun correctedLineNamesTheBandAndTheDate() {
        // 1_700_000_000_000 ms is 2023-11-14 in UTC.
        val line = DiscoveryFingerprint.correctedSummaryLine("طابعة مؤكدة", 1_700_000_000_000L)
        assertEquals("طابعة مؤكدة — تصحيح المستخدم بتاريخ 2023-11-14", line)
    }

    @Test
    fun noCorrectionMeansNoLineSoTheCallerKeepsItsOwn() {
        assertEquals("", DiscoveryFingerprint.correctedSummaryLine("", 1_700_000_000_000L))
        assertEquals("", DiscoveryFingerprint.correctedSummaryLine("طابعة مؤكدة", 0L))
    }

    // ---- the correction outranks the machine verdict ---------------------------------------

    private fun weakSignals() = DiscoveryFingerprint.signalsFromProbe(
        ip = "192.168.1.50",
        observedAtMs = 1_700_000_000_000L,
        openPorts = listOf(9100),
        httpAnswered = false,
        web80 = false,
        web443 = false,
        snmpAnswered = false,
        protocol = "",
        protocolConfidence = 0,
        protocolBanner = "",
        httpTitle = "",
        httpServer = "",
        httpBody = "",
        snmpSysDescr = "",
        snmpModel = "",
        snmpPrinterName = "",
        macAddress = "",
        macVendor = "",
        mdnsServiceType = "",
        mdnsTxtRecords = emptyList(),
        reverseDnsName = ""
    )

    @Test
    fun aWeakDeviceIsNotConfirmedBeforeTheCorrection() {
        val verdict = DiscoveryFingerprint.evaluate(weakSignals())
        assertTrue(
            "a bare open port must never be a confirmed printer (51.27)",
            verdict.band != DeviceBand.CONFIRMED_PRINTER
        )
        assertTrue(verdict.confidence < DiscoveryFingerprint.CONFIRMED_THRESHOLD)
    }

    @Test
    fun correctionToConfirmedRaisesTheBandAndTheScore() {
        val before = DiscoveryFingerprint.evaluate(weakSignals())
        val correction = DiscoveryFingerprint.storedCorrection("طابعة مؤكدة", 1_700_000_000_000L)!!
        val after = DiscoveryFingerprint.applyUserCorrection(before, correction)

        assertEquals(DeviceBand.CONFIRMED_PRINTER, after.band)
        assertTrue(
            "51.24: the correction raises confidence instead of being overwritten",
            after.confidence >= DiscoveryFingerprint.CONFIRMED_THRESHOLD
        )
        assertTrue(after.confidence > before.confidence)
        val entry = after.evidence.last()
        assertEquals(FingerprintLayer.USER_CORRECTION, entry.layer)
        assertEquals(1_700_000_000_000L, entry.observedAtMs)
        // The machine evidence is kept as it was collected, not replaced (51.3).
        assertTrue(after.evidence.size == before.evidence.size + 1)
    }

    @Test
    fun correctionToUnknownDropsTheBandBelowCandidate() {
        val before = DiscoveryFingerprint.evaluate(weakSignals())
        val correction = DiscoveryFingerprint.storedCorrection("جهاز غير معروف", 1_700_000_000_000L)!!
        val after = DiscoveryFingerprint.applyUserCorrection(before, correction)

        assertEquals(DeviceBand.UNKNOWN_DEVICE, after.band)
        assertTrue(after.confidence < DiscoveryFingerprint.CANDIDATE_THRESHOLD)
    }

    @Test
    fun correctionToCandidateNeverReachesConfirmed() {
        val before = DiscoveryFingerprint.evaluate(weakSignals())
        val correction = DiscoveryFingerprint.storedCorrection("جهاز محتمل", 1_700_000_000_000L)!!
        val after = DiscoveryFingerprint.applyUserCorrection(before, correction)

        assertEquals(DeviceBand.PRINTER_CANDIDATE, after.band)
        assertTrue(after.confidence >= DiscoveryFingerprint.CANDIDATE_THRESHOLD)
        assertTrue(after.confidence < DiscoveryFingerprint.CONFIRMED_THRESHOLD)
    }
}
