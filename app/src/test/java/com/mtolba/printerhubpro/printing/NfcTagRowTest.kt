package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** §51.29: a tag supplies an address, not a capability. */
class NfcTagRowTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private fun row(ip: String = "192.168.1.50"): PrinterDevice =
        NfcTagRow.from(
            ip = ip,
            name = "Office",
            channel = "NFC",
            endpoint = "ipp://192.168.1.50:631/ipp/print",
            source = "tag",
            healthSummary = "discovered",
            statusDetails = "channel NFC"
        )

    @Test
    fun aTagSuppliesNoProtocolFlags() {
        val r = row()
        assertFalse(r.rawSupported)
        assertFalse(r.ippSupported)
        assertFalse(r.webSupported)
        assertFalse(r.lpdSupported)
    }

    @Test
    fun aTagSuppliesNoUrls() {
        val r = row()
        assertEquals("", r.webUrl)
        assertEquals("", r.ippUrl)
    }

    @Test
    fun aTagModelStringIsNotKeptAsEvidence() {
        assertEquals("", row().modelHint)
    }

    @Test
    fun aTagRowCarriesNoVerdictAndDerivesNone() {
        val r = row()
        assertNull(DiscoveryFingerprint.bandOf(r.diagnosticsJson))
        assertNull(r.storedVerdict())
    }

    @Test
    fun aTagWithAnAddressKeepsTheAddressAndName() {
        val r = row()
        assertEquals("192.168.1.50", r.ip)
        assertEquals("Office", r.name)
        assertEquals("ipp://192.168.1.50:631/ipp/print", r.connectionAddress)
    }

    @Test
    fun aTagNameNeverBecomesTheUsersNameForThePrinter() {
        // customName outranks every discovered name for good, so a sticker that set it would rename
        // the printer permanently on one tap. The tag's name stays the discovered name, which a probe
        // replaces with what the device actually calls itself.
        assertEquals("", row().customName)
        assertEquals("Office", row().name)
    }

    @Test
    fun aTagWithoutAnAddressIsANotice() {
        val r = row(ip = "")
        assertEquals("Notice", r.category)
        assertEquals("0.0.0.0", r.ip)
    }
}
