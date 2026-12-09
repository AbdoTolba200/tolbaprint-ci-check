package com.mtolba.printerhubpro.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The guard the send used to carry, decided here so it can be tested without the send.
 *
 * The first test is the red-first one: the Wi-Fi Direct row it describes passes today's check - a non-blank
 * `connectionAddress` - and has nowhere to send a job.
 */
class RowPrinterAddressUsabilityTest {

    private val mac = "02:11:22:33:44:55"

    private fun peerRow() = PrinterDevice(
        id = "peer-1",
        name = "HP LaserJet M404",
        ip = "0.0.0.0",
        connectionType = "Wi-Fi Direct",
        connectionAddress = mac
    )

    /** The row that made the old check dead: no protocol, no address, and a MAC where the blank check looked. */
    @Test
    fun aWiFiDirectPeerWithNoEndpointAndOnlyItsMacHasNoUsableAddress() {
        val row = peerRow()
        assertTrue("the old check passed this row because the MAC is not blank", row.connectionAddress.isNotBlank())
        assertFalse("a MAC is not an address to send to", PrinterAddressUsability.hasUsableAddress(row))
    }

    /** The half that must not be refused: an ordinary printer on its own address. */
    @Test
    fun anOrdinaryPrinterOnItsOwnAddressIsUsable() {
        val row = PrinterDevice(
            id = "lan-1",
            name = "Office printer",
            ip = "192.168.1.50",
            connectionAddress = ""
        )
        assertTrue(PrinterAddressUsability.hasUsableAddress(row))
    }

    /** A row that knows its protocol is usable even with no address on it, which is the clause carried over. */
    @Test
    fun aRowWithAKnownProtocolIsUsableWithNoAddress() {
        val row = PrinterDevice(
            id = "raw-1",
            name = "Known printer",
            ip = "0.0.0.0",
            rawSupported = true,
            connectionAddress = ""
        )
        assertTrue(PrinterAddressUsability.hasUsableAddress(row))
    }

    /** USB is a real route with no address at all. */
    @Test
    fun aUsbPrinterIsUsableWithNoAddress() {
        val row = PrinterDevice(
            id = "usb-1",
            name = "Cable printer",
            ip = "0.0.0.0",
            connectionType = "USB",
            connectionAddress = ""
        )
        assertTrue(PrinterAddressUsability.hasUsableAddress(row))
    }

    /**
     * Why the rule cannot be `HostShape.isHostShaped` alone: that function reads a MAC's five colons as an IPv6
     * literal and calls it host-shaped, and it accepts the unspecified address. Both are refused here.
     */
    @Test
    fun aMacIsHostShapedButIsNotDialableAndNeitherIsTheUnspecifiedAddress() {
        assertTrue("HostShape reads the MAC as an IPv6 literal", HostShape.isHostShaped(mac))
        assertFalse("a MAC is not dialable", PrinterAddressUsability.isDialable(mac))
        assertFalse(PrinterAddressUsability.isDialable("0.0.0.0"))
        assertFalse(PrinterAddressUsability.isDialable("::"))
        assertFalse(PrinterAddressUsability.isDialable(""))
        assertTrue(PrinterAddressUsability.isDialable("192.168.49.1"))
        assertTrue("a hostname is dialable", PrinterAddressUsability.isDialable("printer.local"))
        assertTrue(PrinterAddressUsability.isDialable("2001:db8::1"))
    }
}
