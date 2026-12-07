package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The spooling text for a job whose page total is not known.
 *
 * This pins the wording, not the arithmetic: the progress callback it belongs to is private and drives a
 * real transport, so there is nothing here to run. What it does prove is that the sentence exists, says
 * the count is unknown, carries the copy that is actually going out, and is written in the app's own
 * language - the three things that replaced an invented "page 1/1".
 */
class SpoolingTextTest {

    @Test
    fun `an unknown page total is said in words, never printed as a number`() {
        val text = SpoolingText.pageCountUnknown("report.pdf", 2, 3)
        assertEquals("جارٍ تجهيز report.pdf — النسخة 2/3، وعدد الصفحات غير معروف", text)
        assertFalse("no invented page number in the sentence", text.contains("page "))
    }

    @Test
    fun `the text names the copy that is going out`() {
        assertEquals(
            "جارٍ تجهيز a.pdf — النسخة 1/1، وعدد الصفحات غير معروف",
            SpoolingText.pageCountUnknown("a.pdf", 1, 1)
        )
    }
}
