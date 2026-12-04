package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NumeralStyleTest {
    @Test fun `exactly two styles exist and each parses to itself`() {
        assertEquals(listOf("western", "arabicIndic"), NumeralStyle.ALL)
        assertEquals("western", NumeralStyle.parse("western"))
        assertEquals("arabicIndic", NumeralStyle.parse("arabicIndic"))
    }

    @Test fun `anything else is null, never a default style`() {
        assertNull(NumeralStyle.parse(null))
        assertNull(NumeralStyle.parse(""))
        assertNull(NumeralStyle.parse(" western"))
        assertNull(NumeralStyle.parse("Western"))
        assertNull(NumeralStyle.parse("hindi"))
    }
}
