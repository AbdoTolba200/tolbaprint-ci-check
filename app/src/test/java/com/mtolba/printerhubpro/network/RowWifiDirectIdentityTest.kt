package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The peer name a Wi-Fi Direct group reports, and what may be looked up from it.
 *
 * The name is all a P2P peer gives: it can be ruled out cheaply and it can never be proven cheaply. These
 * cases pin the ruling out, and pin that a candidate is permission to probe and not a claim about the peer.
 */
class RowWifiDirectIdentityTest {

    @Test
    fun aPrinterThatNamesItsModelIsAModelWithItsVendor() {
        val n = WifiDirectPeerIdentity.classify("DIRECT-3f-HP OfficeJet Pro 9010 series")
        assertEquals(WifiDirectPeerIdentity.Name.Model("HP OfficeJet Pro 9010 series", "hp"), n)

        val brother = WifiDirectPeerIdentity.classify("DIRECT-7a-Brother HL-L2350DW")
        assertEquals(WifiDirectPeerIdentity.Name.Model("Brother HL-L2350DW", "brother"), brother)
    }

    @Test
    fun aGenericNameIsRuledOutWhateverElseItHolds() {
        assertEquals(WifiDirectPeerIdentity.Name.Generic, WifiDirectPeerIdentity.classify("DIRECT-12-AndroidShare_4321"))
        assertEquals(WifiDirectPeerIdentity.Name.Generic, WifiDirectPeerIdentity.classify("Wi-Fi Direct Printer"))
        assertEquals(WifiDirectPeerIdentity.Name.Generic, WifiDirectPeerIdentity.classify("DIRECT-a1-p2p"))
    }

    @Test
    fun noNameIsNotTheSameAsAGenericOne() {
        assertEquals(WifiDirectPeerIdentity.Name.Absent, WifiDirectPeerIdentity.classify(null))
        assertEquals(WifiDirectPeerIdentity.Name.Absent, WifiDirectPeerIdentity.classify("   "))
        assertEquals(WifiDirectPeerIdentity.Name.Absent, WifiDirectPeerIdentity.classify("DIRECT-3f-"))
    }

    @Test
    fun aProductLookingNameIsACandidateAndClaimsNoVendorItCannotSee() {
        // A desktop is called DESKTOP-9F2K1A and reads exactly like a model number. It is a candidate, and
        // nothing here says it is a printer - only the probe can.
        val pc = WifiDirectPeerIdentity.classify("DESKTOP-9F2K1A")
        assertEquals(WifiDirectPeerIdentity.Name.Model("DESKTOP-9F2K1A", null), pc)
    }

    @Test
    fun noClaimIsMadeUntilTheGroupGivesAnAddress() {
        // The name is a model, but the group has not formed: the peer stays the notice it is.
        assertNull(WifiDirectPeerIdentity.claimFor("DIRECT-3f-HP OfficeJet Pro 9010", null))
        assertNull(WifiDirectPeerIdentity.claimFor("DIRECT-3f-HP OfficeJet Pro 9010", ""))
        assertNull(WifiDirectPeerIdentity.claimFor("DIRECT-3f-HP OfficeJet Pro 9010", "0.0.0.0"))
        assertNull(WifiDirectPeerIdentity.claimFor("DIRECT-3f-HP OfficeJet Pro 9010", "::"))
    }

    @Test
    fun aGenericNameIsNeverProbedEvenWithAnAddress() {
        assertNull(WifiDirectPeerIdentity.claimFor("DIRECT-12-AndroidShare_4321", "192.168.49.1"))
        assertNull(WifiDirectPeerIdentity.claimFor("Wi-Fi Direct Printer", "192.168.49.1"))
    }

    @Test
    fun aFormedGroupWithAModelNameGivesThePrintersOwnPage() {
        val claim = WifiDirectPeerIdentity.claimFor("DIRECT-3f-HP OfficeJet Pro 9010", "192.168.49.1")
        assertEquals("HP OfficeJet Pro 9010", claim?.name)
        assertEquals("hp", claim?.make)
        assertEquals("http://192.168.49.1/", claim?.webAddress)
        assertTrue(claim!!.webAddress.startsWith("http://"))
    }
}
