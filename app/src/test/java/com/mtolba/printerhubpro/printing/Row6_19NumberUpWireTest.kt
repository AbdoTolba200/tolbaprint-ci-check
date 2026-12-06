package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 6.19: the n-up the job asked for reaches the engine, and asking for nothing stays silent.
 *
 * The Rust wire test proves what the engine writes into the request (number-up for 4-up, no attribute
 * for none or one-up). This is the Kotlin half: the number is in the options the engine is handed only
 * when it is more than one page per side, so an untouched job cannot look like a job that asked for
 * one-up.
 */
class Row6_19NumberUpWireTest {

    @Test
    fun `a chosen number_up is in the options the engine receives`() {
        val json = RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions(pagesPerSheet = 4))
        assertTrue(json.contains("\"pagesPerSheet\":4"))
    }

    @Test
    fun `one up and no choice both leave the key absent`() {
        assertFalse(RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions(pagesPerSheet = null)).contains("pagesPerSheet"))
        assertFalse(RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions(pagesPerSheet = 1)).contains("pagesPerSheet"))
    }

    @Test
    fun `the value is only sent when the printer advertised it`() {
        val advertised = """{"ippNumberUpSupported":[1,2,4]}"""
        val silent = """{"ippMinMarginMm":5}"""
        // The submit path sends only a value in this list; a printer that said nothing advertises none.
        assertTrue(IppLayoutCapabilities.storedNumberUp(advertised)?.contains(4) == true)
        assertTrue(IppLayoutCapabilities.storedNumberUp(silent)?.contains(4) != true)
        assertEquals(OptionAvailability.UNKNOWN, IppLayoutCapabilities.numberUpAvailability(silent))
    }
}
