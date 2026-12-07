package com.mtolba.printerhubpro.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.8: `isUsable` is a Kotlin property over the parsed fields, not a parse result, so its
 * assertions stay here while the parse itself is tested in
 * native/printer_core/src/protocol_readers.rs. These are exactly the isUsable cases the deleted
 * TlsIdentityReaderTest asserted before the parse moved; the case-by-case check of that deletion
 * found them with no counterpart, which is why this file exists.
 */
class TlsIdentityUsabilityTest {

    @Test
    fun anIdentityIsUsableWhenEitherFieldIsPresent() {
        assertTrue(
            TlsIdentityReader.TlsIdentity(
                commonName = "HP LaserJet M404dn",
                organization = "Hewlett-Packard"
            ).isUsable
        )
        assertTrue(TlsIdentityReader.TlsIdentity(commonName = "EPSON ET-2750 Series").isUsable)
        assertTrue(TlsIdentityReader.TlsIdentity(organization = "Canon Inc.").isUsable)
    }

    @Test
    fun anIdentityWithNeitherFieldIsNotUsable() {
        assertFalse(TlsIdentityReader.TlsIdentity().isUsable)
        assertFalse(TlsIdentityReader.TlsIdentity(commonName = "  ", organization = " ").isUsable)
    }
}
