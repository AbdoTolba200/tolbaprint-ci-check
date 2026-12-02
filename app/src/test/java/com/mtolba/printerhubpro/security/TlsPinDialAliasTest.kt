package com.mtolba.printerhubpro.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Pins are saved under the printer's host; the print path dials the resolved IP. Pure helpers
 * only: the engine calls need the native library, and the certificate compare itself is the
 * engine's (see the pinned-certificate tests in ipp.rs). Fingerprints here are hand-written.
 */
class TlsPinDialAliasTest {
    private val savedUnderHost = "ab".repeat(32)
    private val otherCertificate = "cd".repeat(32)

    @Test
    fun pinSavedUnderTheHostIsTheOneEnforcedWhenTheIpIsDialled() {
        assertEquals(savedUnderHost, TlsPinStore.pinForDial(savedUnderHost, ""))
    }

    @Test
    fun theIpPresentingTheSavedCertificateMatches() {
        val enforced = TlsPinStore.pinForDial(savedUnderHost, "")
        assertEquals(TlsPinStore.State.PINNED_MATCH, TlsPinStore.decide(enforced, savedUnderHost.uppercase()))
    }

    @Test
    fun theIpPresentingADifferentCertificateIsNotAMatch() {
        val enforced = TlsPinStore.pinForDial(savedUnderHost, "")
        assertEquals(TlsPinStore.State.PINNED_CHANGED, TlsPinStore.decide(enforced, otherCertificate))
    }

    @Test
    fun aliasNeverWidensThePin() {
        // Two saved values still yield exactly one enforced fingerprint, the host's, never either-or.
        val enforced = TlsPinStore.pinForDial(savedUnderHost, otherCertificate)
        assertEquals(savedUnderHost, enforced)
        assertNotEquals(TlsPinStore.State.PINNED_MATCH, TlsPinStore.decide(enforced, otherCertificate))
    }

    @Test
    fun noPinAnywhereStaysBlank() {
        assertEquals("", TlsPinStore.pinForDial("", ""))
        assertEquals(TlsPinStore.State.NOT_PINNED, TlsPinStore.decide("", savedUnderHost))
    }

    @Test
    fun aPinSavedUnderTheDialledAddressItselfStillApplies() {
        assertEquals(otherCertificate, TlsPinStore.pinForDial("", otherCertificate))
    }
}
