package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §51.16: below 50 the device is listed among the devices on the network and never offered as a printer.
 *
 * The first test is the row that made this necessary: a host that answered on 9100 and nothing else. The scan
 * sees an open port, the row would carry RAW, and a printer picker would offer a device nobody identified.
 */
class Row51_16UnknownDeviceIsListedAndNeverOfferedTest {

    private fun verdict(
        confidence: Int,
        band: DeviceBand,
        looksLikeNonPrinter: Boolean = false
    ) = FingerprintVerdict(
        confidence = confidence,
        band = band,
        evidence = emptyList(),
        contradictions = emptyList(),
        looksLikeNonPrinter = looksLikeNonPrinter
    )

    /** A port answered. That is a sign of life, and it is not a printer. */
    @Test
    fun aDeviceBelowFiftyKeepsNoProtocolAndIsNotOffered() {
        val unknown = verdict(confidence = 20, band = DeviceBand.UNKNOWN_DEVICE)
        assertFalse("an unknown device may not be offered", DeviceOffer.offeredAsPrinter(unknown))
        val flags = DeviceOffer.protocolFlags(
            verdict = unknown,
            observedRaw = true,
            observedIpp = true,
            observedLpd = true
        )
        assertEquals(DeviceOffer.ProtocolFlags(raw = false, ipp = false, lpd = false), flags)
        assertFalse("no protocol means nothing to submit against", flags.any)
    }

    /** 50..84 is a candidate: it keeps what was observed, and its action is verification. */
    @Test
    fun aCandidateKeepsItsFlagsSoItCanBeVerified() {
        val candidate = verdict(confidence = 60, band = DeviceBand.PRINTER_CANDIDATE)
        assertTrue(DeviceOffer.offeredAsPrinter(candidate))
        val flags = DeviceOffer.protocolFlags(candidate, observedRaw = true, observedIpp = false, observedLpd = false)
        assertEquals(DeviceOffer.ProtocolFlags(raw = true, ipp = false, lpd = false), flags)
        assertEquals(DeviceAction.VERIFY, candidate.primaryAction)
    }

    /** A confirmed printer keeps what was observed, and it is the only state whose action is print. */
    @Test
    fun aConfirmedPrinterKeepsItsFlags() {
        val confirmed = verdict(confidence = 92, band = DeviceBand.CONFIRMED_PRINTER)
        assertTrue(DeviceOffer.offeredAsPrinter(confirmed))
        val flags = DeviceOffer.protocolFlags(confirmed, observedRaw = true, observedIpp = true, observedLpd = true)
        assertTrue(flags.any)
        assertEquals(DeviceAction.PRINT, confirmed.primaryAction)
    }

    /** A device that named itself as something else is not offered even when its score reached a candidate band. */
    @Test
    fun aDeviceThatLooksLikeSomethingElseIsNeverOffered() {
        val router = verdict(confidence = 70, band = DeviceBand.PRINTER_CANDIDATE, looksLikeNonPrinter = true)
        assertFalse(DeviceOffer.offeredAsPrinter(router))
        assertEquals(DeviceOffer.ProtocolFlags(raw = false, ipp = false, lpd = false), DeviceOffer.protocolFlags(router, true, true, true))
        assertEquals(DeviceAction.IGNORE, router.primaryAction)
    }

    /** The offer never invents a flag: a port that did not answer stays unanswered whatever the band says. */
    @Test
    fun theOfferNeverInventsAFlag() {
        val confirmed = verdict(confidence = 92, band = DeviceBand.CONFIRMED_PRINTER)
        val flags = DeviceOffer.protocolFlags(confirmed, observedRaw = false, observedIpp = false, observedLpd = false)
        assertFalse(flags.any)
    }
}
