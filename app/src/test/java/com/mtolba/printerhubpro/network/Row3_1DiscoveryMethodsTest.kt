package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.intake.NdefRecordData
import com.mtolba.printerhubpro.intake.NfcNdefDecoder
import com.mtolba.printerhubpro.intake.PrintServiceDirectory
import com.mtolba.printerhubpro.model.DiscoveryChannel
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.repo.PrinterSaveValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 3.1: one case per discovery method the sentence names (Wi-Fi/LAN, Wi-Fi Direct, Bluetooth,
 * USB OTG, NFC, Android Print Framework, mDNS, manual IP, manual hostname, manual port, subnet).
 * Pure JVM: each case calls the code that decides what that method may report. Hardware answers
 * (a real peer, a real tag) are the user's device test, not this one.
 */
class Row3_1DiscoveryMethodsTest {

    @Test fun everyChannelTheAppDiscoversWithIsNamed() {
        val names = DiscoveryChannel.values().map { it.name }.toSet()
        assertEquals(setOf("LAN", "MDNS", "WIFI_DIRECT", "BLUETOOTH", "NFC", "USB"), names)
    }

    // The LAN/subnet bound this class used to assert through SweepPlan now lives in the engine
    // (native/printer_core/src/discovery/scan_policy.rs and lib.rs sweep_gate_tests): a private prefix, 1..254,
    // at most 254 hosts, and a refusal rather than a clamp. It cannot be asserted from a JVM test any more,
    // because the rule runs behind JNI and the Rust library is not loaded in unit tests. A test here would pass
    // for every input, which is worse than no test.

    @Test fun mdnsServiceTypesAreRecognised() {
        assertEquals("IPP", PrinterNetworkTools.parseMdnsProtocolGuess("_ipp._tcp."))
        assertEquals("RAW", PrinterNetworkTools.parseMdnsProtocolGuess("_pdl-datastream._tcp."))
    }

    @Test fun usbAndBluetoothPrintersAreSavableOnlyWithARealTransportIdentity() {
        val usb = PrinterDevice(
            name = "USB Printer", ip = "10.255.3.4", category = "Discovered",
            connectionType = "USB", connectionAddress = "usb:1208:1536:1002", discoveryChannels = "USB",
        )
        assertTrue(PrinterSaveValidation.validate(usb).allowed)
        val usbNoIdentity = usb.copy(connectionAddress = "USB host ready")
        assertFalse(PrinterSaveValidation.validate(usbNoIdentity).allowed)
        val bt = PrinterDevice(
            name = "BT Printer", ip = "10.255.9.9", category = "Discovered",
            connectionType = "Bluetooth", connectionAddress = "AA:BB:CC:11:22:33", discoveryChannels = "BLUETOOTH",
        )
        assertTrue(PrinterSaveValidation.validate(bt).allowed)
        assertFalse(PrinterSaveValidation.validate(bt.copy(connectionAddress = "Permission/Adapter required")).allowed)
    }

    @Test fun aWifiDirectPeerIsNeverSavedAsAPrinter() {
        // A peer's MAC proves nothing about a protocol, so it is a notice until a probe says otherwise.
        val peer = PrinterDevice(
            name = "P2P peer", ip = "0.0.0.0", category = "Notice", connectionType = "Wi-Fi Direct",
            connectionAddress = "aa:bb:cc:dd:ee:ff", discoveryChannels = "WIFI_DIRECT",
        )
        assertFalse(PrinterSaveValidation.validate(peer).allowed)
        assertFalse(peer.ippSupported || peer.rawSupported || peer.lpdSupported)
    }

    @Test fun nfcTagGivesAnAddressToProbeAndNothingElse() {
        val record = NdefRecordData(
            NfcNdefDecoder.TNF_WELL_KNOWN, "U".toByteArray(),
            byteArrayOf(0x03) + "192.168.1.40:631".toByteArray(Charsets.UTF_8),
        )
        val content = NfcNdefDecoder.decode(listOf(record))
        assertEquals("http://192.168.1.40:631", content.discoveryTarget)
        assertEquals("", NfcNdefDecoder.decode(emptyList()).discoveryTarget)
    }

    @Test fun printFrameworkServicesAreNamedByTheirOwnPackage() {
        assertEquals("android.printservice.PrintService", PrintServiceDirectory.PRINT_SERVICE_ACTION)
        assertEquals("com.vendor.print.AddActivity", PrintServiceDirectory.qualify(".AddActivity", "com.vendor.print"))
        assertEquals("com.vendor.print.AddActivity", PrintServiceDirectory.qualify("AddActivity", "com.vendor.print"))
        assertEquals("org.other.Add", PrintServiceDirectory.qualify("org.other.Add", "com.vendor.print"))
    }

    @Test fun manualIpHostnameAndPortSurviveTheSaveGate() {
        val byIp = PrinterDevice(name = "Manual IP", ip = "192.168.1.55", endpointHost = "192.168.1.55", endpointPort = 631)
        assertTrue(PrinterSaveValidation.validate(byIp).allowed)
        val byHostname = PrinterDevice(name = "Manual host", ip = "192.168.1.56", endpointHost = "office-printer.local", endpointPort = 2525)
        assertTrue(PrinterSaveValidation.validate(byHostname).allowed)
        assertEquals(2525, byHostname.endpointPort)
        // A manual entry that never resolved to an address is not saved as a printer.
        assertFalse(PrinterSaveValidation.validate(byIp.copy(ip = "")).allowed)
    }
}
