package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.8: subject DNs as devices actually present them. The expected values are the literals a
 * certificate carries; none of them is produced by the parser itself.
 */
class TlsIdentityReaderTest {

    @Test
    fun aTypicalPrinterSubjectGivesVendorAndModel() {
        val identity = TlsIdentityReader.parseSubject("CN=HP LaserJet M404dn, O=Hewlett-Packard, C=US")
        assertEquals("HP LaserJet M404dn", identity.commonName)
        assertEquals("Hewlett-Packard", identity.organization)
        assertTrue(identity.isUsable)
    }

    @Test
    fun theOrderOfAttributesDoesNotMatter() {
        val identity = TlsIdentityReader.parseSubject("O=Brother Industries, CN=HL-L2350DW, C=JP")
        assertEquals("HL-L2350DW", identity.commonName)
        assertEquals("Brother Industries", identity.organization)
    }

    @Test
    fun aCommonNameAloneIsUsable() {
        val identity = TlsIdentityReader.parseSubject("CN=EPSON ET-2750 Series")
        assertEquals("EPSON ET-2750 Series", identity.commonName)
        assertEquals("", identity.organization)
        assertTrue(identity.isUsable)
    }

    @Test
    fun anOrganizationAloneIsUsable() {
        val identity = TlsIdentityReader.parseSubject("O=Canon Inc.")
        assertEquals("", identity.commonName)
        assertEquals("Canon Inc.", identity.organization)
        assertTrue(identity.isUsable)
    }

    @Test
    fun anAttributeLetterInsideAValueIsNotAnAttribute() {
        // "O=" inside the CN value must not be read as the organization.
        val identity = TlsIdentityReader.parseSubject("CN=Office O=Something Model, OU=Print")
        assertEquals("Office O=Something Model", identity.commonName)
        assertEquals("", identity.organization)
    }

    @Test
    fun aQuotedValueKeepsItsText() {
        val identity = TlsIdentityReader.parseSubject("CN=\"Xerox WorkCentre 7845\", O=\"Xerox Corporation\"")
        assertEquals("Xerox WorkCentre 7845", identity.commonName)
        assertEquals("Xerox Corporation", identity.organization)
    }

    @Test
    fun anEscapedCommaStaysInsideTheValue() {
        val identity = TlsIdentityReader.parseSubject("CN=Kyocera TASKalfa\\, 3551ci, O=KYOCERA")
        assertEquals("Kyocera TASKalfa, 3551ci", identity.commonName)
        assertEquals("KYOCERA", identity.organization)
    }

    @Test
    fun anEmptySubjectIsNotUsable() {
        assertFalse(TlsIdentityReader.parseSubject("").isUsable)
        assertFalse(TlsIdentityReader.parseSubject("   ").isUsable)
    }

    @Test
    fun aClosedPortIsNotAnError() {
        val identity = TlsIdentityReader.read("127.0.0.1", 1, 200)
        assertFalse(identity.isUsable)
    }
}
