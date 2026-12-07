package com.mtolba.printerhubpro.network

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
 * user reads - the card's kind (kindLabel) or the card's service line (serviceSummaryLabel). Change either
 * mapping back to "Unknown device" and the first test fails on the assertion that names it.
 *
 * What this test asserts now, and what it does not: the engine answers which kind a device is and which
 * service line it gets (discovery::device_kind), so the behaviour for the no-ports case is asserted in the
 * Rust tests `nothing_observed_answers_the_row_6_20_sentence` and
 * `a_device_with_no_ports_and_no_band_has_no_service_line`. What is left here is the word: both spelling
 * functions still answer the one sentence for the key that state carries, and they are pure, so this file
 * still says what the card shows for that state without needing the runtime.
 *
 * Never compiled locally: the first compile and run of this file is the CI one.
 */
@RunWith(RobolectricTestRunner::class)
class Row6_20NoConfirmedProtocolLabelTest {

    @Test
    fun a_device_that_confirmed_nothing_is_labelled_with_the_sentence_in_both_surfaces() {
        assertEquals(
            PrinterNetworkTools.NO_CONFIRMED_PROTOCOL_LABEL,
            PrinterNetworkTools.serviceSummaryLabel(PrinterNetworkTools.NOTHING_CONFIRMED_KEY)
        )
        assertEquals(
            PrinterNetworkTools.NO_CONFIRMED_PROTOCOL_LABEL,
            PrinterNetworkTools.kindLabel(PrinterNetworkTools.NOTHING_CONFIRMED_KEY)
        )
    }

    @Test
    fun neither_surface_calls_the_state_a_kind_of_device() {
        assertNotEquals(
            "Unknown device",
            PrinterNetworkTools.serviceSummaryLabel(PrinterNetworkTools.NOTHING_CONFIRMED_KEY)
        )
        assertNotEquals(
            "Unknown device",
            PrinterNetworkTools.kindLabel(PrinterNetworkTools.NOTHING_CONFIRMED_KEY)
        )
    }

    @Test
    fun the_sentence_is_the_one_the_app_already_used_for_this_state() {
        assertEquals("لا بروتوكول طباعة مؤكد", PrinterNetworkTools.NO_CONFIRMED_PROTOCOL_LABEL)
    }
}
