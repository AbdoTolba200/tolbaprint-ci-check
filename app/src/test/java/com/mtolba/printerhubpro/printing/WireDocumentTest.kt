package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 8.55 / 8.25: the descriptor tells the transport which converted document it is holding. */
class WireDocumentTest {

    @Test
    fun `an uncountable page count stays unknown and is never zero`() {
        val wire = WireDocument("application/pdf", null, WireDocument.Origin.OFFICE_CONVERTED)
        assertNull(wire.pages)
    }

    @Test
    fun `the two converted origins are not the same document`() {
        val slides = WireDocument("application/pdf", 4, WireDocument.Origin.SLIDES_PDF)
        val office = WireDocument("application/pdf", 4, WireDocument.Origin.OFFICE_CONVERTED)
        assertEquals("both travel as PDF", slides.mime, office.mime)
        assertNotEquals("but they are not the same origin", slides.origin, office.origin)
    }
}
