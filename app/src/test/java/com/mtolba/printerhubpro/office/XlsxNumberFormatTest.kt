package com.mtolba.printerhubpro.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The number formats this slice claims, and the two things it refuses to guess.
 *
 * The expected dates were worked out independently of this code, with a plain calendar, before the
 * tests were written: 46063 is 2026-02-10, 1 is 1900-01-01, 59 is 1900-02-28, 61 is 1900-03-01, and
 * serial 60 is the day Excel keeps and the calendar does not.
 */
class XlsxNumberFormatTest {

    private fun shown(code: String?, value: Double): String =
        (XlsxNumberFormat.apply(code, value) as XlsxNumberFormat.Outcome.Shown).text

    @Test
    fun `a date serial becomes the date the calendar has`() {
        assertEquals("2026-02-10", shown("yyyy-mm-dd", 46063.0))
        assertEquals("1900-01-01", shown("yyyy-mm-dd", 1.0))
        assertEquals("1900-02-28", shown("yyyy-mm-dd", 59.0))
        assertEquals("1900-03-01", shown("yyyy-mm-dd", 61.0))
        assertEquals("10/02/2026", shown("dd/mm/yyyy", 46063.0))
        assertEquals("2026/02/10", shown("yyyy/mm/dd", 46063.0))
    }

    @Test
    fun `the phantom twenty-ninth of February is refused, not shifted`() {
        assertNull(XlsxNumberFormat.dateFromSerial(60.0))
        val outcome = XlsxNumberFormat.apply("yyyy-mm-dd", 60.0)
        assertTrue("serial 60 must not print a date", outcome is XlsxNumberFormat.Outcome.Unsupported)
        assertEquals("60", (outcome as XlsxNumberFormat.Outcome.Unsupported).raw)
    }

    @Test
    fun `percentages, grouping and decimals follow the code`() {
        assertEquals("26%", shown("0%", 0.256))
        assertEquals("25.60%", shown("0.00%", 0.256))
        assertEquals("1,234.50", shown("#,##0.00", 1234.5))
        assertEquals("1,235", shown("#,##0", 1234.5))
        assertEquals("1235", shown("0", 1234.5))
        assertEquals("1234.50", shown("0.00", 1234.5))
    }

    @Test
    fun `general shows the number as it is, without inventing decimals`() {
        assertEquals("42", shown("General", 42.0))
        assertEquals("0.256", shown("General", 0.256))
        assertEquals("1234.5", shown(null, 1234.5))
    }

    @Test
    fun `a format this slice does not know is refused with its code and the raw value`() {
        val outcome = XlsxNumberFormat.apply("0.0E+00", 1234.5)
        assertTrue(outcome is XlsxNumberFormat.Outcome.Unsupported)
        val unsupported = outcome as XlsxNumberFormat.Outcome.Unsupported
        assertEquals("1234.5", unsupported.raw)
        assertEquals("0.0E+00", unsupported.code)
    }

    @Test
    fun `a currency code is not silently treated as plain`() {
        val outcome = XlsxNumberFormat.apply("\"EGP\" #,##0.00", 1234.5)
        // The quoted literal is stripped, leaving a pattern this slice does not list, so it refuses
        // rather than printing a number that looks priced and is not.
        assertTrue(outcome is XlsxNumberFormat.Outcome.Unsupported)
    }
}
