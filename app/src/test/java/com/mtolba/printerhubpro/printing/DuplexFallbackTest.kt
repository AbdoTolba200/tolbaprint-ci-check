package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Same defect family as colour: a duplex mode nobody chose and the printer never reported is AUTO
 * (omitted on every wire), never SIMPLEX. SIMPLEX is a claim that the job prints one-sided.
 * Behaviour-red before the change (the fallbacks are SIMPLEX). Plain JUnit; unbuilt.
 */
class DuplexFallbackTest {

    @Test
    fun setup_state_default_duplex_is_auto_not_simplex() {
        assertEquals(DuplexMode.AUTO, PrintSetupState().duplexMode)
    }

    @Test
    fun capability_state_with_no_reported_duplex_modes_offers_only_auto() {
        val printer = PrinterDevice(
            name = "p", ip = "192.0.2.10", ippSupported = true, capabilityTruth = "AVAILABLE"
        )
        val state = resolveCapabilityState(printer, PrinterProtocol.IPP, false)
        assertEquals(listOf(DuplexMode.AUTO), state.duplexModes)
        assertFalse(DuplexMode.SIMPLEX in state.duplexModes)
        assertEquals(listOf(DuplexMode.AUTO), emptyCapabilityState(null, PrinterProtocol.AUTO, false).duplexModes)
    }

    @Test
    fun a_reported_duplex_list_is_kept_as_reported() {
        val printer = PrinterDevice(
            name = "p", ip = "192.0.2.10", ippSupported = true, capabilityTruth = "AVAILABLE",
            supportedDuplexModes = "SIMPLEX,DUPLEX_LONG"
        )
        val state = resolveCapabilityState(printer, PrinterProtocol.IPP, false)
        assertEquals(listOf(DuplexMode.SIMPLEX, DuplexMode.DUPLEX_LONG), state.duplexModes)
    }
}
