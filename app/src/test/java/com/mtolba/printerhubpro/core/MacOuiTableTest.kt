package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** §51.4: the MAC OUI signal. No guess is allowed, and a randomized MAC names no vendor. */
class MacOuiTableTest {

    @Test
    fun everyMacNotationResolvesToTheSamePrefix() {
        assertEquals("008077", MacOuiTable.normalize("00:80:77:AA:BB:CC"))
        assertEquals("008077", MacOuiTable.normalize("00-80-77-aa-bb-cc"))
        assertEquals("008077", MacOuiTable.normalize("008077aabbcc"))
        assertEquals("008077", MacOuiTable.normalize("008077"))
        assertEquals("", MacOuiTable.normalize(""))
        assertEquals("", MacOuiTable.normalize("not-a-mac"))
    }

    @Test
    fun aKnownPrinterVendorIsNamed() {
        assertEquals("Brother", MacOuiTable.vendorName("00:80:77:12:34:56"))
        assertEquals("HP", MacOuiTable.vendorName("3C:D9:2B:11:22:33"))
        assertEquals("Canon", MacOuiTable.vendorName("00:1E:8F:01:02:03"))
        assertTrue(MacOuiTable.isPrinterVendor("00:00:AA:11:22:33"))
    }

    @Test
    fun anUnknownPrefixStaysUnknownInsteadOfGuessing() {
        assertEquals("", MacOuiTable.vendorName("DE:AD:BE:EF:00:01"))
        assertNull(MacOuiTable.lookup("DE:AD:BE:EF:00:01"))
        assertFalse(MacOuiTable.isPrinterVendor("DE:AD:BE:EF:00:01"))
    }

    @Test
    fun aRandomisedMacIsNeverAttributedToAVendor() {
        // 0x02 bit set: locally administered, which is what phone and VM randomisation uses.
        val randomised = "02:80:77:AA:BB:CC"
        assertTrue(MacOuiTable.isLocallyAdministered(randomised))
        assertEquals("", MacOuiTable.vendorName(randomised))
        assertNull(MacOuiTable.lookup(randomised))
        assertFalse(MacOuiTable.isLocallyAdministered("00:80:77:AA:BB:CC"))
    }

    @Test
    fun aNonPrinterVendorIsKnownButNotAPrinterVendor() {
        assertEquals("Cisco", MacOuiTable.vendorName("00:00:0C:11:22:33"))
        assertFalse(MacOuiTable.isPrinterVendor("00:00:0C:11:22:33"))
        assertFalse(MacOuiTable.isLocallyAdministered("00:00:0C:11:22:33"))
    }

    @Test
    fun theTableReportsItsOwnSize() {
        assertTrue(MacOuiTable.size >= 20)
    }
}
