package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 29.5 and 30.5: where a capability value came from, how old it is, and whether that is enough
 * to call it confirmed. The rules here are the ones the selection decision scores.
 */
class CapabilityTrustTest {

    private val now = 1_767_000_000_000L
    private val minute = 60_000L

    private fun device(
        name: String = "Office Printer",
        ip: String = "10.0.0.10",
        truth: String = CapabilityAvailability.UNKNOWN.name,
        syncAt: Long = 0L,
        ipp: Boolean = false,
        snmp: Boolean = false,
        lpd: Boolean = false,
        classification: String = "غير معروف",
        catalogSource: String = "UNRESOLVED",
        catalogModelName: String = "",
        vendorProfile: String = "عام",
        modelProfileKey: String = "",
        colorModes: String = "",
        capabilitiesJson: String = ""
    ) = PrinterDevice(
        name = name,
        ip = ip,
        capabilityTruth = truth,
        lastCapabilitiesSync = syncAt,
        ippSupported = ipp,
        snmpSupported = snmp,
        lpdSupported = lpd,
        endpointClassification = classification,
        catalogSource = catalogSource,
        catalogModelName = catalogModelName,
        vendorProfile = vendorProfile,
        modelProfileKey = modelProfileKey,
        supportedColorModes = colorModes,
        capabilitiesJson = capabilitiesJson
    )

    @Test
    fun `a printer that told us nothing is unknown, never unsupported`() {
        val trust = CapabilityTrustRules.resolve(device(), now)
        assertEquals(CapabilitySource.NONE, trust.source)
        assertEquals(CapabilityFreshness.UNKNOWN, trust.freshness)
        assertEquals(-1L, trust.ageMs)
        assertEquals(AttributeConfidence.INFERRED, trust.confidence)
        assertFalse(trust.liveConfirmed)
        assertEquals("", trust.protocol)
        assertTrue(trust.note.isNotBlank())
        // The attribute layer keeps its own tri-state: nothing stored is UNKNOWN, not UNSUPPORTED.
        val attributes = CapabilityConfidence.buildAttributes(CapabilityInputs.from(device()))
        assertTrue(attributes.all { it.state == AttributeState.UNKNOWN })
    }

    @Test
    fun `a fresh successful query is the only thing called confirmed`() {
        val trust = CapabilityTrustRules.resolve(
            device(truth = CapabilityAvailability.AVAILABLE.name, syncAt = now - 5_000L, ipp = true),
            now
        )
        assertEquals(CapabilitySource.LIVE_PROTOCOL, trust.source)
        assertEquals(CapabilityFreshness.FRESH, trust.freshness)
        assertEquals(AttributeConfidence.CONFIRMED, trust.confidence)
        assertTrue(trust.liveConfirmed)
        assertEquals("IPP", trust.protocol)
        assertEquals(5_000L, trust.ageMs)
        assertEquals(2.0, CapabilityTrustRules.scoreAdjustment(trust), 0.0001)
    }

    @Test
    fun `an old successful query is still a live read but not a confirmation`() {
        val trust = CapabilityTrustRules.resolve(
            device(truth = CapabilityAvailability.AVAILABLE.name, syncAt = now - 3 * 24 * 60 * minute, ipp = true),
            now
        )
        assertEquals(CapabilitySource.LIVE_PROTOCOL, trust.source)
        assertEquals(CapabilityFreshness.STALE, trust.freshness)
        assertEquals(AttributeConfidence.REPORTED, trust.confidence)
        assertFalse(trust.liveConfirmed)
        assertEquals(-1.0, CapabilityTrustRules.scoreAdjustment(trust), 0.0001)
        assertTrue(trust.note.contains("3 يوم"))
    }

    @Test
    fun `a partial verification is reported, not confirmed`() {
        val trust = CapabilityTrustRules.resolve(
            device(truth = CapabilityAvailability.LIMITED.name, syncAt = now - minute, snmp = true),
            now
        )
        assertEquals(CapabilitySource.LIVE_PROTOCOL, trust.source)
        assertEquals(CapabilityFreshness.FRESH, trust.freshness)
        assertEquals(AttributeConfidence.REPORTED, trust.confidence)
        assertFalse(trust.liveConfirmed)
    }

    @Test
    fun `a model file is the weakest evidence and says so`() {
        val trust = CapabilityTrustRules.resolve(
            device(catalogSource = "CATALOG", catalogModelName = "HP LaserJet M404dn"),
            now
        )
        assertEquals(CapabilitySource.CATALOG_MODEL, trust.source)
        assertEquals(AttributeConfidence.INFERRED, trust.confidence)
        assertFalse(trust.liveConfirmed)
        assertEquals(-4.5, CapabilityTrustRules.scoreAdjustment(trust), 0.0001)
        assertTrue(trust.note.contains("HP LaserJet M404dn"))
    }

    @Test
    fun `a vendor profile is better than a model file and still not live`() {
        val vendor = CapabilityTrustRules.resolve(
            device(name = "Hallway M404", ip = "10.0.0.21", vendorProfile = "HP LaserJet Pro", modelProfileKey = "hp-m404"),
            now
        )
        assertEquals(CapabilitySource.VENDOR_PROFILE, vendor.source)
        assertEquals(-3.5, CapabilityTrustRules.scoreAdjustment(vendor), 0.0001)
        // When both exist the weaker evidence wins the label: a catalogue entry is not upgraded by a
        // vendor string that happens to sit next to it.
        val both = CapabilityTrustRules.resolve(
            device(
                name = "Hallway M404 (catalog)",
                ip = "10.0.0.22",
                vendorProfile = "HP LaserJet Pro",
                modelProfileKey = "hp-m404",
                catalogSource = "CATALOG",
                catalogModelName = "HP LaserJet M404dn"
            ),
            now
        )
        assertEquals(CapabilitySource.CATALOG_MODEL, both.source)
    }

    @Test
    fun `stored values with no source are not live`() {
        val trust = CapabilityTrustRules.resolve(device(colorModes = "color,monochrome"), now)
        assertEquals(CapabilitySource.STORED_SNAPSHOT, trust.source)
        assertEquals(AttributeConfidence.INFERRED, trust.confidence)
        assertFalse(trust.liveConfirmed)
        assertEquals(-2.5, CapabilityTrustRules.scoreAdjustment(trust), 0.0001)
    }

    @Test
    fun `declared protocols are named and unrecorded ones are not claimed`() {
        val trust = CapabilityTrustRules.resolve(
            device(
                truth = CapabilityAvailability.AVAILABLE.name,
                syncAt = now - minute,
                ipp = true,
                snmp = true,
                lpd = true,
                classification = "IPP"
            ),
            now
        )
        assertEquals("IPP,LPD,SNMP", trust.protocol)
        // The endpoint classification is itself a declaration of the protocol the endpoint speaks, so
        // it is named when no flag repeats it.
        val classifiedOnly = CapabilityTrustRules.resolve(
            device(truth = CapabilityAvailability.AVAILABLE.name, syncAt = now - minute, classification = "IPP"),
            now
        )
        assertEquals("IPP", classifiedOnly.protocol)
        // An unrecognised classification names no protocol at all.
        val unclassified = CapabilityTrustRules.resolve(
            device(truth = CapabilityAvailability.AVAILABLE.name, syncAt = now - minute),
            now
        )
        assertEquals("", unclassified.protocol)
        assertTrue(unclassified.note.contains("بروتوكول غير مسجل"))
    }

    @Test
    fun `an explicit unsupported statement is reported while the trust stays empty`() {
        val trust = CapabilityTrustRules.resolve(device(truth = CapabilityAvailability.UNSUPPORTED.name), now)
        assertEquals(CapabilitySource.NONE, trust.source)
        assertFalse(trust.liveConfirmed)
        val attributes = CapabilityConfidence.buildAttributes(
            CapabilityInputs.from(device(truth = CapabilityAvailability.UNSUPPORTED.name))
        )
        assertTrue(attributes.all { it.state == AttributeState.UNSUPPORTED })
        assertTrue(attributes.all { it.confidence == AttributeConfidence.REPORTED })
    }

    @Test
    fun `the freshness window belongs to the caller`() {
        val syncedAt = now - 10 * minute
        val fresh = CapabilityTrustRules.resolve(
            device(truth = CapabilityAvailability.AVAILABLE.name, syncAt = syncedAt, ipp = true),
            now,
            staleAfterMs = 30 * minute
        )
        val stale = CapabilityTrustRules.resolve(
            device(truth = CapabilityAvailability.AVAILABLE.name, syncAt = syncedAt, ipp = true),
            now,
            staleAfterMs = 5 * minute
        )
        assertEquals(CapabilityFreshness.FRESH, fresh.freshness)
        assertEquals(CapabilityFreshness.STALE, stale.freshness)
        assertTrue(fresh.liveConfirmed)
        assertFalse(stale.liveConfirmed)
    }

    @Test
    fun `no trust information scores nothing and every tier is ordered`() {
        assertEquals(0.0, CapabilityTrustRules.scoreAdjustment(null), 0.0001)
        val live = CapabilityTrustRules.scoreAdjustment(
            CapabilityTrust(CapabilitySource.LIVE_PROTOCOL, "IPP", CapabilityFreshness.FRESH, 1_000L, AttributeConfidence.CONFIRMED, true, "x")
        )
        val staleLive = CapabilityTrustRules.scoreAdjustment(
            CapabilityTrust(CapabilitySource.LIVE_PROTOCOL, "IPP", CapabilityFreshness.STALE, 999_999L, AttributeConfidence.REPORTED, false, "x")
        )
        val stored = CapabilityTrustRules.scoreAdjustment(
            CapabilityTrust(CapabilitySource.STORED_SNAPSHOT, "", CapabilityFreshness.UNKNOWN, -1L, AttributeConfidence.INFERRED, false, "x")
        )
        val vendor = CapabilityTrustRules.scoreAdjustment(
            CapabilityTrust(CapabilitySource.VENDOR_PROFILE, "", CapabilityFreshness.UNKNOWN, -1L, AttributeConfidence.INFERRED, false, "x")
        )
        val catalog = CapabilityTrustRules.scoreAdjustment(
            CapabilityTrust(CapabilitySource.CATALOG_MODEL, "", CapabilityFreshness.UNKNOWN, -1L, AttributeConfidence.INFERRED, false, "x")
        )
        val none = CapabilityTrustRules.scoreAdjustment(
            CapabilityTrust(CapabilitySource.NONE, "", CapabilityFreshness.UNKNOWN, -1L, AttributeConfidence.INFERRED, false, "x")
        )
        assertTrue(live > 0.0)
        assertTrue(staleLive < live)
        assertTrue(stored < staleLive)
        assertTrue(vendor < stored)
        assertTrue(catalog < vendor)
        assertTrue(none < catalog)
        assertNotEquals(live, catalog)
    }
}
