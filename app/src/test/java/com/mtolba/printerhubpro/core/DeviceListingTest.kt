package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 51.29: a completely unknown device appears in the devices-on-network list with active
 * verification, without any claim about its type - and a host that showed nothing at all is
 * not listed, because nothing was observed to list.
 */
class DeviceListingTest {

    private fun verdict(band: DeviceBand, nonPrinter: Boolean = false, evidence: List<FingerprintEvidence> = emptyList()) =
        FingerprintVerdict(
            confidence = 0,
            band = band,
            evidence = evidence,
            contradictions = emptyList(),
            looksLikeNonPrinter = nonPrinter
        )

    @Test
    fun aHostThatShowedNothingIsNotListed() {
        assertEquals(DeviceListing.HIDDEN, DiscoveryFingerprint.listingFor(verdict(DeviceBand.UNKNOWN_DEVICE), false))
    }

    @Test
    fun anUnknownDeviceThatAnsweredIsListedAsUnknown() {
        assertEquals(DeviceListing.LISTED_UNKNOWN, DiscoveryFingerprint.listingFor(verdict(DeviceBand.UNKNOWN_DEVICE), true))
    }

    @Test
    fun aNonPrinterIsStillADeviceOnTheNetwork() {
        // 51.28 forbids showing it as a printer; it does not forbid listing it as a device.
        assertEquals(
            DeviceListing.LISTED_UNKNOWN,
            DiscoveryFingerprint.listingFor(verdict(DeviceBand.UNKNOWN_DEVICE, nonPrinter = true), true)
        )
    }

    @Test
    fun aCandidateAndAConfirmedPrinterKeepTheirState() {
        assertEquals(DeviceListing.LISTED_CANDIDATE, DiscoveryFingerprint.listingFor(verdict(DeviceBand.PRINTER_CANDIDATE), true))
        assertEquals(DeviceListing.LISTED_CONFIRMED, DiscoveryFingerprint.listingFor(verdict(DeviceBand.CONFIRMED_PRINTER), true))
    }

    @Test
    fun evidenceAloneIsASignOfLife() {
        val observed = FingerprintEvidence(
            layer = FingerprintLayer.MDNS,
            source = "mDNS",
            claim = "advertised _ipp._tcp.",
            weight = 8,
            observedAtMs = 1_700_000_000_000L
        )
        assertEquals(
            DeviceListing.LISTED_UNKNOWN,
            DiscoveryFingerprint.listingFor(verdict(DeviceBand.UNKNOWN_DEVICE, evidence = listOf(observed)), false)
        )
    }
}
