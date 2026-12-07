package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 6.19 route 1: n-up comes from what the printer advertised, and silence is not a refusal.
 *
 * The chain this guards: number-up-supported is requested and parsed by the engine, stamped into the
 * printer's capability record, read back here, and used to gate the picker and the validator. A printer
 * that said nothing must read as "the app cannot tell", never as "this printer refuses n-up" - the same
 * absent-is-not-zero rule the margins row was about, in a new place.
 */
class Row6_19NumberUpCapabilityTest {

    private fun attrs(vararg pairs: Pair<String, String>) = pairs.toList()

    @Test
    fun `the advertised values are kept exactly as reported`() {
        val layout = IppLayoutCapabilities.numberUpFrom(
            attrs("number-up-supported" to "1, 2, 4, 6, 9, 16")
        )
        assertEquals(listOf(1, 2, 4, 6, 9, 16), layout.numberUp)
    }

    @Test
    fun `a printer that says nothing gives null, not an empty list`() {
        val layout = IppLayoutCapabilities.numberUpFrom(attrs("print-scaling-supported" to "fit"))
        assertNull(layout.numberUp)
        // And the picker must not be offered on that: the app cannot tell either way.
        assertEquals(OptionAvailability.UNKNOWN, IppLayoutCapabilities.numberUpAvailability("{}"))
        assertEquals(OptionAvailability.UNKNOWN, IppLayoutCapabilities.numberUpAvailability(""))
    }

    @Test
    fun `nonsense values are dropped rather than carried`() {
        val layout = IppLayoutCapabilities.numberUpFrom(
            attrs("number-up-supported" to "0, 2, -4, two, 2")
        )
        // Zero and negative are not sheet counts, text is not a number, and a repeat is one value.
        assertEquals(listOf(2), layout.numberUp)
    }

    @Test
    fun `the stamped record is read back and gates the picker`() {
        val json = """{"ippNumberUpSupported":[1,2,4],"ippLayoutSource":"IPP_GET_PRINTER_ATTRIBUTES"}"""
        assertEquals(listOf(1, 2, 4), IppLayoutCapabilities.storedNumberUp(json))
        assertEquals(OptionAvailability.AVAILABLE, IppLayoutCapabilities.numberUpAvailability(json))
        // A record written before this key existed has no opinion, which is UNKNOWN rather than a refusal.
        assertNull(IppLayoutCapabilities.storedNumberUp("""{"ippMinMarginMm":5}"""))
    }

    @Test
    fun `the validator refuses only against what was advertised`() {
        // Advertised 1, 2 and 4: 5 is refused, and the sentence names the printer's support.
        val advertised = PrintSettingsSupport(pagesPerSheet = setOf(1, 2, 4))
        assertEquals(
            listOf("pagesPerSheet"),
            PrintSettingsValidator.validate(PrintSettingsRequest(pagesPerSheet = 5), advertised).map { it.field }
        )
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(pagesPerSheet = 4), advertised).isEmpty())
        // Silent: the spec's own values apply, and that is unchanged by this row.
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(pagesPerSheet = 4), PrintSettingsSupport()).isEmpty())
        assertFalse(PrintSettingsValidator.validate(PrintSettingsRequest(pagesPerSheet = 1), PrintSettingsSupport()).isNotEmpty())
    }
}
