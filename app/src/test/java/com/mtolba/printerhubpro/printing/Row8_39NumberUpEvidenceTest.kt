package com.mtolba.printerhubpro.printing

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 8.39 / 6.19: the pages-per-side choices reach the printer only when the printer itself said which
 * values it takes, and the app used to ask only after a job with two or more copies had already run.
 *
 * These are the pure rules the one-time read is built on: when a row still needs asking, and what the row
 * looks like after the attempt. The read itself is a native IPP call and does not run here.
 */
class Row8_39NumberUpEvidenceTest {

    @Test
    fun `a row that never heard from the printer is asked once`() {
        assertTrue(IppLayoutCapabilities.needsNumberUpRead(""))
        assertTrue(IppLayoutCapabilities.needsNumberUpRead("""{"ippMinMarginMm":5}"""))
        // An unreadable row is evidence of nothing, so it is asked too.
        assertTrue(IppLayoutCapabilities.needsNumberUpRead("not json"))
    }

    @Test
    fun `a printer that named its values is never asked`() {
        assertFalse(IppLayoutCapabilities.needsNumberUpRead("""{"ippNumberUpSupported":[1,2,4]}"""))
    }

    @Test
    fun `a printer that answered with silence is not asked on every screen open`() {
        val silent = IppLayoutCapabilities.withNumberUpChecked("""{"ippMinMarginMm":5}""", 1_700_000_000_000L)
        assertFalse(IppLayoutCapabilities.needsNumberUpRead(silent))
        // The attempt is recorded and nothing is claimed about number-up.
        assertNull(IppLayoutCapabilities.storedNumberUp(silent))
    }

    @Test
    fun `recording the attempt keeps every other key and the reported values`() {
        val before = """{"ippNumberUpSupported":[1,2,4],"ippMinMarginMm":5,"ippLayoutSource":"IPP_GET_PRINTER_ATTRIBUTES"}"""
        val after = IppLayoutCapabilities.withNumberUpChecked(before, 1_700_000_000_000L)
        val obj = JSONObject(after)
        assertEquals(1_700_000_000_000L, obj.getLong(IppLayoutCapabilities.NUMBER_UP_CHECKED_KEY))
        assertEquals(5, obj.getInt("ippMinMarginMm"))
        assertEquals("IPP_GET_PRINTER_ATTRIBUTES", obj.getString("ippLayoutSource"))
        assertEquals(listOf(1, 2, 4), IppLayoutCapabilities.storedNumberUp(after))
    }

    @Test
    fun `the picker reads the same list the send gate does`() {
        val advertised = IppLayoutCapabilities.withNumberUpChecked("""{"ippNumberUpSupported":[2,4]}""", 1L)
        assertEquals(listOf(2, 4), IppLayoutCapabilities.storedNumberUp(advertised))
        assertEquals(OptionAvailability.AVAILABLE, IppLayoutCapabilities.numberUpAvailability(advertised))
        assertTrue(IppLayoutCapabilities.storedNumberUp(advertised)?.contains(4) == true)
    }
}
