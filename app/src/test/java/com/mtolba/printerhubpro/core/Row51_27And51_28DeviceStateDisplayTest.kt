package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.testing.EngineRequiredRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Row 51.27 and row 51.28, the display decision rather than the signals.
 *
 * The row 51.27 sentence: a device that answers only on port 9100 and whose MAC belongs to a
 * printer vendor is shown as a possible device, with its evidence, and never as a confirmed
 * printer. The row 51.28 sentence: a device that is not a printer, such as a network camera or a
 * file server, is never shown as a printer in any state.
 *
 * What this test pins, and the line each assertion fails at:
 *  - a bare-vendor-MAC host is not a confirmed printer and is never offered the PRINT action
 *    (DiscoveryFingerprint.kt:139-145 and :152-156 are the rules; the assertions below fail if
 *    either stops holding).
 *  - a host carrying a non-printer token is not offered for printing at all and its one action is
 *    IGNORE (DiscoveryFingerprint.kt:150).
 *
 * What this test does NOT cover:
 *  - the band itself. Which band a bare MAC lands in is the engine's decision (evaluate delegates
 *    to RustNetBridge.fingerprintEvaluate), so this asserts what may be OFFERED, not what the
 *    engine called the device. If the band ever becomes CONFIRMED_PRINTER for a bare MAC, the
 *    first two assertions fail, which is the regression that matters.
 *  - the probe-to-signal mapping. That is DiscoveryFingerprintSignalsTest in the sibling file.
 *  - the card that draws the state, or the Arabic label of the band.
 */
class Row51_27And51_28DeviceStateDisplayTest {

    @get:Rule
    val engineRequired = EngineRequiredRule()

    private val at = 1_764_000_000_000L

    private fun signals(
        openPorts: List<Int> = emptyList(),
        macVendor: String = "",
        macAddress: String = "",
        nonPrinterTokens: List<String> = emptyList(),
        ssdpDeviceType: String = ""
    ) = FingerprintSignals(
        ip = "192.168.1.77",
        observedAtMs = at,
        openPorts = openPorts,
        macVendor = macVendor,
        macAddress = macAddress,
        nonPrinterTokens = nonPrinterTokens,
        ssdpDeviceType = ssdpDeviceType
    )

    @Test
    fun `a printer vendor mac on port 9100 alone is never a confirmed printer`() {
        val verdict = DiscoveryFingerprint.evaluate(
            signals(
                openPorts = listOf(9100),
                macVendor = "HP",
                macAddress = "3C:52:82:11:22:33"
            )
        )
        assertFalse("a MAC and an open port are evidence, not confirmation", verdict.isConfirmedPrinter)
        assertNotEquals(
            "nothing may offer to print from a device that was never confirmed",
            DeviceAction.PRINT,
            verdict.primaryAction
        )
    }

    @Test
    fun `a device that says it is not a printer is never offered for printing`() {
        val verdict = DiscoveryFingerprint.evaluate(
            signals(
                openPorts = listOf(80, 443),
                nonPrinterTokens = listOf("network camera"),
                ssdpDeviceType = "urn:schemas-upnp-org:device:Basic:1"
            )
        )
        assertTrue("the non-printer marker must be recorded", verdict.looksLikeNonPrinter)
        assertFalse("a non-printer is never offered for printing", verdict.mayBeOfferedForPrinting)
        assertEquals("its one action is ignore", DeviceAction.IGNORE, verdict.primaryAction)
    }
}
