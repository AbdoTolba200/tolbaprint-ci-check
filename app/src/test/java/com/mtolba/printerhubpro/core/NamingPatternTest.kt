package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.12: a hostname that follows a vendor's own default naming scheme names that vendor even
 * when the device answered nothing else. The hostnames below are the shapes the vendors ship;
 * the expected vendors are literals, not values the code under test produces for itself.
 */
class NamingPatternTest {

    @Test
    fun hpDefaultPrefix() {
        assertEquals("HP", DiscoveryFingerprint.vendorFromHostname("NPI1A2B3C"))
    }

    @Test
    fun brotherDefaultPrefix() {
        assertEquals("Brother", DiscoveryFingerprint.vendorFromHostname("BRN0011223344"))
        assertEquals("Brother", DiscoveryFingerprint.vendorFromHostname("BRW0011223344.local"))
    }

    @Test
    fun xeroxAndRicohPrefixes() {
        assertEquals("Xerox", DiscoveryFingerprint.vendorFromHostname("XRX0000AA"))
        assertEquals("Ricoh", DiscoveryFingerprint.vendorFromHostname("RICOH-1234"))
    }

    @Test
    fun kyoceraUnderscorePrefix() {
        assertEquals("Kyocera", DiscoveryFingerprint.vendorFromHostname("KM_12345678"))
    }

    @Test
    fun aVendorNameInsideAHostnameStillCounts() {
        assertEquals("Epson", DiscoveryFingerprint.vendorFromHostname("epson-2f3a1c"))
        assertEquals("Lexmark", DiscoveryFingerprint.vendorFromHostname("lexmark-mx410"))
    }

    @Test
    fun aGenericHostnameNamesNoVendor() {
        assertEquals("", DiscoveryFingerprint.vendorFromHostname("office-printer-01"))
        assertEquals("", DiscoveryFingerprint.vendorFromHostname("my-laptop"))
        assertEquals("", DiscoveryFingerprint.vendorFromHostname(""))
        assertEquals("", DiscoveryFingerprint.vendorFromHostname("   "))
    }

    @Test
    fun theVendorIsRecordedAsEvidenceWithItsSourceAndTime() {
        val verdict = DiscoveryFingerprint.evaluate(
            DiscoveryFingerprint.signalsFromProbe(
                ip = "192.168.1.30",
                observedAtMs = 1_700_000_000_000L,
                openPorts = emptyList(),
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
                mdnsServiceType = "",
                mdnsTxtRecords = emptyList(),
                reverseDnsName = "NPI1A2B3C"
            )
        )
        val naming = verdict.evidence.filter { it.layer == FingerprintLayer.NAMING }
        assertTrue("the hostname must produce naming evidence", naming.isNotEmpty())
        assertTrue(
            "the claim must name the vendor the hostname follows",
            naming.any { it.claim.contains("HP") }
        )
        assertTrue(naming.all { it.observedAtMs == 1_700_000_000_000L })
    }

    @Test
    fun theNamingEvidenceNamesWhereTheNameCameFromAndNeverClaimsADhcpLease() {
        // §51.12: the name source is reverse DNS / the mDNS hostname. An app cannot read another
        // host's DHCP leases without root, so the evidence must not imply it did.
        val verdict = DiscoveryFingerprint.evaluate(
            DiscoveryFingerprint.signalsFromProbe(
                ip = "192.168.1.30",
                observedAtMs = 1_700_000_000_000L,
                openPorts = emptyList(),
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
                mdnsServiceType = "",
                mdnsTxtRecords = emptyList(),
                reverseDnsName = "HP-LaserJet-M404"
            )
        )
        val naming = verdict.evidence.filter { it.layer == FingerprintLayer.NAMING }
        assertTrue(
            "the source must name both channels the app can actually read",
            naming.any { it.source == "Reverse DNS / mDNS hostname" }
        )
        assertTrue(
            "the claim must say it is not a DHCP lease",
            naming.any { it.claim.contains("not a DHCP lease") }
        )
    }
}
