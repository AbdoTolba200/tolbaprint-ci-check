package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Same defect family as paper size and quality: a colour mode nobody chose and the printer never
 * reported is AUTO ("printer decides", omitted on every wire), never MONO. MONO is a claim that the
 * job prints in black and white, and it also made colour printers print grey.
 * Behaviour-red before the change (the fallbacks are MONO). Plain JUnit; unbuilt.
 */
class ColorFallbackTest {

    @Test
    fun setup_state_default_colour_is_auto_not_mono() {
        assertEquals(ColorMode.AUTO, PrintSetupState().colorMode)
    }

    @Test
    fun capability_state_with_no_reported_colour_modes_offers_only_auto() {
        val printer = PrinterDevice(
            name = "p", ip = "192.0.2.10", ippSupported = true, capabilityTruth = "AVAILABLE"
        )
        val state = resolveCapabilityState(printer, PrinterProtocol.IPP, false)
        assertEquals(listOf(ColorMode.AUTO), state.colorModes)
        assertFalse(ColorMode.MONO in state.colorModes)
        assertEquals(listOf(ColorMode.AUTO), emptyCapabilityState(null, PrinterProtocol.AUTO, false).colorModes)
    }

    @Test
    fun a_reported_colour_list_is_kept_as_reported() {
        val printer = PrinterDevice(
            name = "p", ip = "192.0.2.10", ippSupported = true, capabilityTruth = "AVAILABLE",
            supportedColorModes = "MONO,COLOR"
        )
        val state = resolveCapabilityState(printer, PrinterProtocol.IPP, false)
        assertEquals(listOf(ColorMode.MONO, ColorMode.COLOR), state.colorModes)
    }
}
