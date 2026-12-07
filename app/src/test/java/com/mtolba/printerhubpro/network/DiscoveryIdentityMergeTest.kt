package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * §3.2 Printer Identity Matching / Duplicate Printer Detection: one physical device that
 * answered on two addresses is one row, matched on the MAC or serial it reported - never on
 * its name, never on a shared blank, and never for a discovery notice.
 */
class DiscoveryIdentityMergeTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private fun printer(
        id: String,
        ip: String,
        mac: String = "",
        serial: String = "",
        channels: String = "LAN",
        category: String = "عام",
        name: String = "Network Printer",
        diagnostics: String = "{}",
        deviceKind: String = "جهاز غير معروف",
        openPorts: String = "631"
    ) = PrinterDevice(
        id = id,
        name = name,
        ip = ip,
        macHint = mac,
        serialHint = serial,
        discoveryChannels = channels,
        category = category,
        diagnosticsJson = diagnostics,
        deviceKind = deviceKind,
        lastOpenPorts = openPorts
    )

    private fun bandJson(band: String, confidence: Int) =
        "{\"confidence\":$confidence,\"band\":\"$band\",\"label\":\"x\",\"evidence\":[],\"contradictions\":[]}"

    @Test
    fun sameMacOnTwoAddressesIsOneDevice() {
        val lan = printer("a", "192.168.1.10", mac = "AA:BB:CC:00:11:22", channels = "LAN")
        val mdns = printer("b", "192.168.1.11", mac = "aa-bb-cc-00-11-22", channels = "MDNS")

        val merged = DiscoveryIdentityMerge.collapseSameDevice(listOf(lan, mdns))

        assertEquals(1, merged.size)
        // The first address seen survives; the superseded one is dropped, not kept as a
        // second endpoint for a later probe to talk to.
        assertEquals("192.168.1.10", merged[0].ip)
        assertEquals("LAN,MDNS", merged[0].discoveryChannels)
    }

    @Test
    fun strongerBandSurvivesTheMerge() {
        val unknown = printer(
            "a", "192.168.1.10", mac = "AA:BB:CC:00:11:22",
            diagnostics = bandJson("UNKNOWN_DEVICE", 20), deviceKind = "جهاز غير معروف"
        )
        val confirmed = printer(
            "b", "192.168.1.11", mac = "AA:BB:CC:00:11:22",
            diagnostics = bandJson("CONFIRMED_PRINTER", 90), deviceKind = "طابعة مؤكدة"
        )

        val merged = DiscoveryIdentityMerge.collapseSameDevice(listOf(unknown, confirmed))

        assertEquals(1, merged.size)
        assertTrue(merged[0].diagnosticsJson.contains("CONFIRMED_PRINTER"))
        assertEquals("طابعة مؤكدة", merged[0].deviceKind)
    }

    @Test
    fun differentMacsStayApart() {
        val first = printer("a", "192.168.1.10", mac = "AA:BB:CC:00:11:22")
        val second = printer("b", "192.168.1.11", mac = "AA:BB:CC:00:11:33")

        assertEquals(2, DiscoveryIdentityMerge.collapseSameDevice(listOf(first, second)).size)
    }

    @Test
    fun sameSerialIsEnoughWhenNoMacWasRead() {
        val first = printer("a", "192.168.1.10", serial = "VNB3R12345")
        val second = printer("b", "192.168.1.11", serial = "vnb3r12345")

        assertEquals(1, DiscoveryIdentityMerge.collapseSameDevice(listOf(first, second)).size)
    }

    @Test
    fun aMacDecidesOverASerial() {
        // Both report the same serial but different MACs: the stronger identity disagrees,
        // so these are not collapsed. A serial can be copied onto a replacement board; the
        // MAC cannot.
        val first = printer("a", "192.168.1.10", mac = "AA:BB:CC:00:11:22", serial = "VNB3R12345")
        val second = printer("b", "192.168.1.11", mac = "AA:BB:CC:00:11:33", serial = "VNB3R12345")

        assertEquals(2, DiscoveryIdentityMerge.collapseSameDevice(listOf(first, second)).size)
    }

    @Test
    fun missingIdentityIsNotAMatch() {
        val first = printer("a", "192.168.1.10")
        val second = printer("b", "192.168.1.11")

        assertEquals(2, DiscoveryIdentityMerge.collapseSameDevice(listOf(first, second)).size)
        assertNull(DiscoveryIdentityMerge.identityKey(first))
    }

    @Test
    fun aNoticeNeverClaimsAnIdentity() {
        val notice = printer(
            "n", "0.0.0.0", mac = "AA:BB:CC:00:11:22", category = "Notice", name = "USB discovery notice"
        )
        val device = printer("d", "192.168.1.10", mac = "AA:BB:CC:00:11:22")

        assertNull(DiscoveryIdentityMerge.identityKey(notice))
        assertEquals(2, DiscoveryIdentityMerge.collapseSameDevice(listOf(notice, device)).size)
    }

    @Test
    fun theAllZeroArpPlaceholderIsNotAnIdentity() {
        assertEquals("", DiscoveryIdentityMerge.normalizeMac("00:00:00:00:00:00"))
        assertEquals("aabbcc001122", DiscoveryIdentityMerge.normalizeMac("AA:BB:CC:00:11:22"))
        assertEquals("", DiscoveryIdentityMerge.normalizeMac("not a mac"))
    }

    @Test
    fun portsAndProtocolsAreUnited() {
        val first = printer("a", "192.168.1.10", mac = "AA:BB:CC:00:11:22", openPorts = "631")
            .copy(ippSupported = true)
        val second = printer("b", "192.168.1.11", mac = "AA:BB:CC:00:11:22", openPorts = "9100")
            .copy(rawSupported = true)

        val merged = DiscoveryIdentityMerge.collapseSameDevice(listOf(first, second)).single()

        assertEquals("631,9100", merged.lastOpenPorts)
        assertTrue(merged.ippSupported)
        assertTrue(merged.rawSupported)
    }
}
