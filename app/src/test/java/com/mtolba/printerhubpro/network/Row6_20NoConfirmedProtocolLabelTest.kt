package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 51.21/6.20: the state "nothing about this device was confirmed" has one sentence, and that sentence is
 * not a device-shaped label.
 *
 * What it would catch: an edit that puts a device label back on the unknown state in either surface the
 * user reads - the card's kind (legacyDeviceKind) or the card's service line (serviceSummaryFor). The
 * mutation it is checked against: change either `else` branch back to "Unknown device" and the first test
 * fails on the assertion that names it.
 *
 * Why band is passed in as null: reading a band needs the classification channel, and the case that matters
 * here is the one where nothing was confirmed, which is what a printer with no diagnostics gives. Passing it
 * keeps the test off the engine so it can still say what the card shows when the engine is the missing part.
 *
 * Never compiled locally: the first compile and run of this file is the CI one.
 */
@RunWith(RobolectricTestRunner::class)
class Row6_20NoConfirmedProtocolLabelTest {

    /** Every protocol flag is false by default, so this device confirmed nothing. */
    private fun silentDevice() = PrinterDevice(name = "device", ip = "10.0.0.9")

    @Test
    fun a_device_that_confirmed_nothing_is_labelled_with_the_sentence_in_both_surfaces() {
        val printer = silentDevice()
        assertEquals(
            PrinterNetworkTools.NO_CONFIRMED_PROTOCOL_LABEL,
            PrinterNetworkTools.serviceSummaryFor(printer, null)
        )
        assertEquals(
            PrinterNetworkTools.NO_CONFIRMED_PROTOCOL_LABEL,
            PrinterNetworkTools.legacyDeviceKind(printer)
        )
    }

    @Test
    fun neither_surface_calls_the_state_a_kind_of_device() {
        val printer = silentDevice()
        assertNotEquals("Unknown device", PrinterNetworkTools.serviceSummaryFor(printer, null))
        assertNotEquals("Unknown device", PrinterNetworkTools.legacyDeviceKind(printer))
    }

    @Test
    fun the_sentence_is_the_one_the_app_already_used_for_this_state() {
        assertEquals("لا بروتوكول طباعة مؤكد", PrinterNetworkTools.NO_CONFIRMED_PROTOCOL_LABEL)
    }
}
