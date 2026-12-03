package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §51.7: the favicon digest is an additional indicator, and only when the catalog table resolves
 * it. The digests below are computed from the bytes "abc" and are written out as literals, so the
 * test proves the digest comes from the bytes and not from anything the code produced earlier.
 */
class FaviconHashTest {

    private val abc = "abc".toByteArray()

    private val catalogJson = """
        {"version": 1, "entries": [
          {"vendor": "HP", "family": "LaserJet", "sha256": "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"},
          {"vendor": "Brother", "family": "HL", "md5": "900150983cd24fb0d6963f7d28e17f72"}
        ]}
    """.trimIndent()

    @Test
    fun theDigestIsComputedFromTheBytes() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", FaviconHash.sha256(abc))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", FaviconHash.md5(abc))
    }

    @Test
    fun emptyBytesHaveNoDigest() {
        assertEquals("", FaviconHash.sha256(ByteArray(0)))
        assertEquals("", FaviconHash.md5(ByteArray(0)))
    }

    @Test
    fun anEmptyCatalogResolvesNothing() {
        assertTrue(FaviconCatalog.EMPTY.isEmpty)
        assertNull(FaviconCatalog.EMPTY.lookup(sha256 = FaviconHash.sha256(abc)))
        assertNull(FaviconCatalog.EMPTY.lookup(md5 = FaviconHash.md5(abc)))
        assertNull(FaviconCatalog.EMPTY.lookupBytes(abc))
    }

    @Test
    fun aMalformedDocumentIsAnEmptyCatalog() {
        assertTrue(FaviconCatalog.parse("").isEmpty)
        assertTrue(FaviconCatalog.parse("   ").isEmpty)
        assertTrue(FaviconCatalog.parse("not json at all").isEmpty)
        assertTrue(FaviconCatalog.parse("""{"entries": "nope"}""").isEmpty)
        assertTrue(FaviconCatalog.parse("""{"entries": []}""").isEmpty)
    }

    @Test
    fun anEntryWithoutAVendorOrAWellFormedDigestIsSkipped() {
        val catalog = FaviconCatalog.parse(
            """
            {"entries": [
              {"vendor": "", "sha256": "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"},
              {"vendor": "Canon", "sha256": "not-a-digest"},
              {"vendor": "Epson"},
              {"vendor": "HP", "sha256": "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"}
            ]}
            """.trimIndent()
        )
        assertEquals(1, catalog.entries.size)
        assertEquals("HP", catalog.entries[0].vendor)
    }

    @Test
    fun theCatalogResolvesTheVendorFromTheDigest() {
        val catalog = FaviconCatalog.parse(catalogJson)
        assertEquals(2, catalog.entries.size)

        val bySha = catalog.lookupBytes(abc)
        assertEquals("HP", bySha?.vendor)
        assertEquals("LaserJet", bySha?.family)

        val byMd5 = catalog.lookup(md5 = "900150983CD24FB0D6963F7D28E17F72")
        assertEquals("Brother", byMd5?.vendor)
        assertEquals("HL", byMd5?.family)
    }

    @Test
    fun anUnknownDigestResolvesNothing() {
        val catalog = FaviconCatalog.parse(catalogJson)
        assertNull(catalog.lookup(sha256 = "0000000000000000000000000000000000000000000000000000000000000000"))
        assertNull(catalog.lookupBytes("other bytes".toByteArray()))
    }

    @Test
    fun aCatalogMatchBecomesOnePieceOfEvidenceThatNamesTheHashAndTheVendor() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.60",
                observedAtMs = 1_700_000_000_000L,
                faviconHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                faviconVendor = "HP"
            )
        )
        val favicon = verdict.evidence.filter { it.layer == FingerprintLayer.FAVICON }
        assertEquals(1, favicon.size)
        assertEquals(6, favicon[0].weight)
        assertTrue("the claim must name the vendor", favicon[0].claim.contains("HP"))
        assertTrue("the claim must name the hash", favicon[0].claim.contains("ba7816bf8f01"))
        assertEquals(1_700_000_000_000L, favicon[0].observedAtMs)
    }

    @Test
    fun theProbeSignalsCarryTheDigestAndTheVendorWhenACallerHasThem() {
        val signals = DiscoveryFingerprint.signalsFromProbe(
            ip = "192.168.1.63",
            observedAtMs = 1_700_000_000_000L,
            openPorts = listOf(80),
            httpAnswered = true,
            web80 = true,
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
            mdnsServiceType = "",
            mdnsTxtRecords = emptyList(),
            reverseDnsName = "",
            faviconHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            faviconVendor = "HP"
        )
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", signals.faviconHash)
        assertEquals("HP", signals.faviconVendor)
        assertTrue(
            DiscoveryFingerprint.evaluate(signals).evidence.any { it.layer == FingerprintLayer.FAVICON }
        )
    }

    @Test
    fun noCatalogMatchMeansNoEvidenceAndNothingShown() {
        val noHash = DiscoveryFingerprint.evaluate(
            FingerprintSignals(ip = "192.168.1.61", observedAtMs = 1L)
        )
        assertTrue(noHash.evidence.none { it.layer == FingerprintLayer.FAVICON })

        // A hash with no catalog resolution is the "table has no such entry" case.
        val unresolved = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.62",
                observedAtMs = 1L,
                faviconHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            )
        )
        assertTrue(unresolved.evidence.none { it.layer == FingerprintLayer.FAVICON })
    }
}
