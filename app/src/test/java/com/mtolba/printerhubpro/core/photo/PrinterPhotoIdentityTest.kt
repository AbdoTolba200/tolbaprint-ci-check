package com.mtolba.printerhubpro.core.photo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ported derivation and tie. Every case here is one the interface lane paid for by probing a real catalogue,
 * so these are regression tests for knowledge rather than for code shape.
 */
class PrinterPhotoIdentityTest {

    private fun identity(model: String, mfg: String? = null, mdl: String? = null) =
        PrinterPhotoIdentityRules.derive(model, mfg, mdl)

    @Test
    fun `a make-and-model string yields the brand and the code`() {
        val id = identity("HP LaserJet Enterprise M404dn")
        assertEquals("HP", id.brand)
        assertTrue("expected M404dn in ${id.codeCandidates}", id.codeCandidates.contains("M404dn"))
        assertTrue(id.canLookUp)
    }

    @Test
    fun `a trailing series is stripped before anything is asked`() {
        val id = identity("Brother HL-L2350DW series")
        assertEquals("Brother", id.brand)
        // deviceModel keeps the string exactly as the device reported it - it is the cache key and the thing an
        // answer ties back to - so the series word is stripped from what is ASKED, not from the record.
        assertEquals("Brother HL-L2350DW series", id.deviceModel)
        assertTrue("expected the joined code in ${id.codeCandidates}", id.codeCandidates.contains("HL-L2350DW"))
        assertTrue(
            "no candidate may carry the series word: ${id.codeCandidates}",
            id.codeCandidates.none { it.contains("series", ignoreCase = true) }
        )
    }

    @Test
    fun `the family word is joined to the code for catalogues that index the marketing name`() {
        val id = identity("Epson EcoTank L3250")
        assertEquals("Epson", id.brand)
        assertTrue("expected EcoTankL3250 in ${id.codeCandidates}", id.codeCandidates.contains("EcoTankL3250"))
    }

    @Test
    fun `a multiword vendor is one brand, not the shorter name inside it`() {
        val id = identity("Konica Minolta bizhub C360i")
        assertEquals("Konica Minolta", id.brand)
        assertTrue(id.codeCandidates.any { it.contains("C360i") })
    }

    @Test
    fun `a generic device string asks nothing at all`() {
        val id = identity("Generic Network Printer")
        assertNull(id.brand)
        assertFalse("a generic string must not be looked up", id.canLookUp)
        assertTrue(id.codeCandidates.isEmpty())
    }

    @Test
    fun `a placeholder in the manufacturer field is not a brand`() {
        val id = identity("Printer", mfg = "unknown")
        assertNull(id.brand)
        assertFalse(id.canLookUp)
    }

    @Test
    fun `the structured field wins over the model string`() {
        val id = identity("Office Printer", mfg = "Brother Industries, Ltd.", mdl = "HL-L2350DW")
        assertEquals("Brother", id.brand)
        assertTrue(id.canLookUp)
    }

    // --- the tie, which is what stops a real answer to a different question ------------------------------------

    @Test
    fun `an answer for a different model does not tie, however real it is`() {
        val id = identity("HP LaserJet Enterprise M404dn")
        assertFalse(
            "an M507dn answer must not stand for an M404dn",
            PrinterPhotoIdentityRules.answerTies(
                title = "HP LaserJet Enterprise M507dn", partCode = "1PV87A", identity = id, code = "M404dn"
            )
        )
    }

    @Test
    fun `an answer that carries the code asked about ties`() {
        val id = identity("HP LaserJet Enterprise M404dn")
        assertTrue(
            PrinterPhotoIdentityRules.answerTies(
                title = "HP LaserJet Enterprise M404dn", partCode = "1PV87A", identity = id, code = "M404dn"
            )
        )
        assertTrue(
            "the part code alone is enough",
            PrinterPhotoIdentityRules.answerTies(
                title = "LaserJet Enterprise", partCode = "M404DN#B19", identity = id, code = "M404dn"
            )
        )
    }

    @Test
    fun `an answer with no title and no code ties to nothing`() {
        val id = identity("HP LaserJet Enterprise M404dn")
        assertFalse(PrinterPhotoIdentityRules.answerTies("", null, id, "M404dn"))
    }

    // --- what may be drawn ------------------------------------------------------------------------------------

    @Test
    fun `a brand wordmark is refused however well it ties`() {
        assertTrue(PrinterPhotoIdentityRules.isBrandWordmark("https://icecat.biz/img/brand/zebra_logo.jpg"))
        assertFalse(PrinterPhotoIdentityRules.isShowableUrl("https://icecat.biz/img/brand/zebra_logo.jpg"))
    }

    @Test
    fun `plain http is refused`() {
        assertFalse(PrinterPhotoIdentityRules.isShowableUrl("http://example.com/printer.jpg"))
        assertTrue(PrinterPhotoIdentityRules.isShowableUrl("https://example.com/printer.jpg"))
    }
}
