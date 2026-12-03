package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §51.10: the TXT record carries the model, the supported languages ("pdl") and free
 * text ("note"/"notes"). Only the model was read before, so a device that stated its
 * languages was scored as if it had said nothing, and a note that named a NAS was invisible.
 */
class MdnsTxtFieldsTest {

    private val at = 1_764_000_000_000L

    private fun signals(txtRecords: List<String>, serviceType: String = "_ipp._tcp.") =
        DiscoveryFingerprint.signalsFromProbe(
            ip = "192.168.1.40",
            observedAtMs = at,
            openPorts = listOf(631),
            httpAnswered = false,
            web80 = false,
            web443 = false,
            snmpAnswered = false,
            protocol = "",
            protocolConfidence = 0,
            protocolBanner = "",
            httpTitle = "",
            httpServer = "",
            httpBody = "",
            snmpSysDescr = "",
            snmpModel = "",
            snmpPrinterName = "",
            macAddress = "",
            macVendor = "",
            mdnsServiceType = serviceType,
            mdnsTxtRecords = txtRecords,
            reverseDnsName = ""
        )

    @Test
    fun theAdvertisedLanguagesAreReadAndCountAsEvidence() {
        val signals = signals(
            listOf(
                "ty=HP LaserJet M404dn",
                "pdl=application/pdf,image/urf",
                "note=3rd floor copy room"
            )
        )
        assertEquals(listOf("application/pdf", "image/urf"), signals.mdnsTxtPdl)
        assertEquals("3rd floor copy room", signals.mdnsTxtNote)

        val verdict = DiscoveryFingerprint.evaluate(signals)
        val pdl = verdict.evidence.filter { it.layer == FingerprintLayer.MDNS && it.claim.contains("supported languages") }
        assertEquals("the language list is one evidence line", 1, pdl.size)
        assertEquals(8, pdl.first().weight)
        assertEquals(at, pdl.first().observedAtMs)
    }

    @Test
    fun aNoteIsIdentityTextAndNeverEvidenceOnItsOwn() {
        // A note is free text a person typed at the printer. It can name a vendor, so it
        // joins the identity text, but it is not a statement that this is a printer.
        val signals = signals(listOf("note=3rd floor copy room"))
        val verdict = DiscoveryFingerprint.evaluate(signals)
        assertTrue(
            "a note must not create evidence by itself: ${verdict.evidence}",
            verdict.evidence.none { it.claim.contains("copy room") }
        )
    }

    @Test
    fun aNoteThatNamesANonPrinterIsStillSeen() {
        val signals = signals(listOf("note=Synology NAS backup box"))
        assertTrue(signals.nonPrinterTokens.contains("nas"))
        val verdict = DiscoveryFingerprint.evaluate(signals)
        assertTrue(verdict.contradictions.isNotEmpty())
    }

    @Test
    fun aTxtRecordWithoutTheseKeysAddsNothing() {
        val signals = signals(emptyList())
        assertTrue(signals.mdnsTxtPdl.isEmpty())
        assertEquals("", signals.mdnsTxtNote)
        val verdict = DiscoveryFingerprint.evaluate(signals)
        assertFalse(verdict.evidence.any { it.source.contains("pdl") })
    }
}
