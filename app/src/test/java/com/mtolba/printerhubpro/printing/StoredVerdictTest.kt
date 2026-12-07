package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test

/**
 * §51.29: a stored row gets the verdict its own evidence supports, and a row with no evidence
 * gets none. Nothing here invents a band, and the observation time is the row's own.
 */
class StoredVerdictTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    /**
     * The engine answers only where libprinter_core is loaded. A JVM unit test has no such library,
     * so an engine-backed assertion here is skipped rather than failed: the same assertion runs on a
     * device, and the engine's own half is proven in Rust.
     */
    private fun engineLoaded(): Boolean = runCatching { DiscoveryFingerprint.bandOf("{}") }.isSuccess

    private val at = 1_764_000_000_000L

    @Test
    fun aRowThatStoredNoEvidenceGetsNoVerdict() {
        val row = PrinterDevice(id = "p1", name = "Manual", ip = "192.168.1.90", lastSeen = at)
        assertNull(row.storedVerdict())
        assertEquals("{}", row.withStoredVerdictIfMissing().diagnosticsJson)
    }

    @Test
    fun aRowThatWasNeverSeenIsNotObserved() {
        val row = PrinterDevice(id = "p2", name = "Never", ip = "192.168.1.91", lastSeen = 0L, mdnsName = "x.local")
        assertNull(row.storedVerdict())
    }

    @Test
    fun anAnnouncedRowGetsAVerdictFromItsOwnAnnouncement() {
        val row = PrinterDevice(
            id = "p3",
            name = "mDNS printer",
            ip = "192.168.1.92",
            lastSeen = at,
            mdnsName = "OfficeJet",
            endpointServiceType = "_ipp._tcp.",
            endpointTxtRecords = "ty=OfficeJet",
            discoveryChannels = "MDNS"
        )
        val verdict = row.storedVerdict()
        assertNotNull(verdict)
        assertTrue(verdict!!.evidence.isNotEmpty())
        // The evidence keeps the row's own observation time, not the time it was derived.
        assertEquals(at, verdict.evidence.first().observedAtMs)
    }

    @Test
    fun aRowThatAlreadyHasABandIsLeftAlone() {
        val stored = "{\"confidence\":90,\"band\":\"CONFIRMED_PRINTER\",\"label\":\"x\",\"evidence\":[],\"contradictions\":[]}"
        val row = PrinterDevice(id = "p4", name = "Known", ip = "192.168.1.93", lastSeen = at, diagnosticsJson = stored)
        assertEquals(stored, row.withStoredVerdictIfMissing().diagnosticsJson)
    }

    @Test
    fun aProtocolFlagIsNotTurnedIntoProvenProtocolEvidence() {
        Assume.assumeTrue("engine-backed: the band lookup needs libprinter_core", engineLoaded())
        // The row records that a protocol was supported, not how it answered.
        val row = PrinterDevice(
            id = "p5",
            name = "Flagged",
            ip = "192.168.1.94",
            lastSeen = at,
            ippSupported = true
        )
        val verdict = row.storedVerdict()
        assertNull(verdict)
        assertEquals(null, DiscoveryFingerprint.bandOf("{}"))
    }

    @Test
    fun aRowBuiltWithoutAnObservationIsSilentEvenThoughLastSeenDefaultsToNow() {
        // PrinterDevice defaults lastSeen to construction time, so "no observation" is not
        // representable as a zero timestamp. What keeps this row silent is that it stored no
        // evidence, not that its clock reads zero.
        val row = PrinterDevice(id = "p6", name = "Manual add", ip = "192.168.1.95")
        assertTrue(row.lastSeen > 0L)
        assertNull(row.storedVerdict())
        assertEquals("{}", row.withStoredVerdictIfMissing().diagnosticsJson)
    }

    @Test
    fun aBrandHintAloneIsNeverCountedAsMacEvidence() {
        // brandHint can come from IPP, a device name or a user edit. No MAC was read here.
        val row = PrinterDevice(id = "p7", name = "Named HP", ip = "192.168.1.96", lastSeen = at, brandHint = "HP")
        assertNull(row.storedVerdict())
        assertEquals("{}", row.withStoredVerdictIfMissing().diagnosticsJson)
    }

    @Test
    fun aBrandHintNextToRealEvidenceAddsNoMacLayer() {
        val row = PrinterDevice(
            id = "p8",
            name = "Announced",
            ip = "192.168.1.97",
            lastSeen = at,
            brandHint = "HP",
            endpointServiceType = "_ipp._tcp.",
            endpointTxtRecords = "ty=OfficeJet",
            discoveryChannels = "MDNS"
        )
        val verdict = row.storedVerdict()!!
        assertTrue(verdict.evidence.isNotEmpty())
        assertTrue(
            "no MAC OUI line without a MAC that was read",
            verdict.evidence.none { it.layer == com.mtolba.printerhubpro.core.FingerprintLayer.MAC_OUI }
        )
        assertTrue(verdict.evidence.none { it.source.contains("MAC") })
    }

    @Test
    fun aModelHintOnARowWhereSnmpNeverAnsweredIsNotSnmpEvidence() {
        val row = PrinterDevice(id = "p9", name = "Typed", ip = "192.168.1.98", lastSeen = at, modelHint = "LaserJet M404", snmpSupported = false)
        assertNull(row.storedVerdict())
    }

    @Test
    fun aModelHintNextToRealEvidenceAddsNoSnmpLayerWithoutAnSnmpAnswer() {
        val row = PrinterDevice(
            id = "p10",
            name = "Announced",
            ip = "192.168.1.99",
            lastSeen = at,
            modelHint = "LaserJet M404",
            snmpSupported = false,
            endpointServiceType = "_ipp._tcp.",
            endpointTxtRecords = "ty=OfficeJet",
            discoveryChannels = "MDNS"
        )
        val verdict = row.storedVerdict()!!
        assertTrue(verdict.evidence.none { it.layer == com.mtolba.printerhubpro.core.FingerprintLayer.SNMP })
        assertTrue(verdict.evidence.none { it.source.contains("SNMP") })
    }

    @Test
    fun aModelHintOnARowThatRecordsAnSnmpAnswerStillCountsAsSnmpIdentity() {
        // The scan writes modelHint from the SNMP reply and sets snmpSupported at the same time.
        val row = PrinterDevice(id = "p11", name = "Scanned", ip = "192.168.1.100", lastSeen = at, modelHint = "LaserJet M404", snmpSupported = true)
        val verdict = row.storedVerdict()!!
        assertTrue(verdict.evidence.any { it.layer == com.mtolba.printerhubpro.core.FingerprintLayer.SNMP })
    }
}
