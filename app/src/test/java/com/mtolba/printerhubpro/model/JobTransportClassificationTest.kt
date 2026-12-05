package com.mtolba.printerhubpro.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 34.1: which channel a job travels over, and whether anything can report the job's state afterwards.
 *
 * The case that started this: a printer reachable over both a USB cable and IPP used to record protocolUsed
 * "IPP" for a job the USB branch carried, because the dispatch checks the transport before it looks at a
 * protocol. It has no status channel, so it must classify as USB and must not report job state.
 */
class JobTransportClassificationTest {

    private fun printer(
        connectionType: String,
        discoveryChannels: String = "",
        ippSupported: Boolean = false
    ) = PrinterDevice(
        name = "test printer",
        ip = "192.168.1.50",
        connectionType = connectionType,
        discoveryChannels = discoveryChannels,
        ippSupported = ippSupported,
        rawSupported = true
    )

    @Test
    fun usbWinsOverIppOnAPrinterThatOffersBoth() {
        val both = printer(connectionType = "USB", ippSupported = true)
        assertEquals(
            "the USB branch runs before the protocol is looked at, so the job is carried over USB",
            JobTransport.USB,
            both.jobTransport()
        )
        assertFalse(
            "a job carried over a cable has no status channel, whatever protocol the row names",
            protocolReportsJobState(PrinterProtocol.IPP.name, both.jobTransport().name)
        )
    }

    @Test
    fun bluetoothPrinterClassifiesAsBluetooth() {
        assertEquals(JobTransport.BLUETOOTH, printer(connectionType = "Bluetooth").jobTransport())
        assertFalse(protocolReportsJobState("IPP", JobTransport.BLUETOOTH.name))
    }

    @Test
    fun lanPrinterClassifiesAsNetwork() {
        assertEquals(
            JobTransport.NETWORK,
            printer(connectionType = "LAN", ippSupported = true).jobTransport()
        )
    }

    @Test
    fun usbSeenOnlyInDiscoveryChannelsStillClassifiesAsUsb() {
        assertEquals(
            "isUsbConnected reads discovery channels too, and the dispatch has always honoured that",
            JobTransport.USB,
            printer(connectionType = "LAN", discoveryChannels = "LAN,USB").jobTransport()
        )
    }

    @Test
    fun onlyIppOverTheNetworkReportsJobState() {
        assertTrue(protocolReportsJobState("IPP", "NETWORK"))
        assertTrue("stored values are matched case-insensitively", protocolReportsJobState("ipp", "network"))
        assertFalse(protocolReportsJobState("RAW", "NETWORK"))
        assertFalse(protocolReportsJobState("LPD", "NETWORK"))
        assertFalse(protocolReportsJobState("AUTO", "NETWORK"))
        assertFalse(protocolReportsJobState("IPP", "USB"))
        assertFalse(protocolReportsJobState("IPP", "BLUETOOTH"))
    }

    @Test
    fun rowsWrittenBeforeTheTransportColumnKeepTodaysBehaviour() {
        assertTrue(
            "a v21 IPP row has no transport recorded and must still be treated as an IPP job",
            protocolReportsJobState("IPP", null)
        )
        assertFalse(protocolReportsJobState("RAW", null))
        assertTrue(
            "a blank transport is not recorded, so an IPP row keeps the pre-v22 fallback and still reports state",
            protocolReportsJobState("IPP", "  ")
        )
        assertFalse(
            "a blank transport cannot turn a protocol without a channel into one",
            protocolReportsJobState("RAW", "  ")
        )
        assertFalse("an unnamed protocol is not a channel", protocolReportsJobState(null, "NETWORK"))
    }

    @Test
    fun labelShowsWhatActuallyCarriedTheJob() {
        val cableJob = job(protocolUsed = "IPP", transport = "USB")
        assertEquals("USB", cableJob.transportOrProtocolLabel())
        assertEquals("الاتصال", cableJob.transportOrProtocolLabelAr())

        val networkJob = job(protocolUsed = "IPP", transport = "NETWORK")
        assertEquals("IPP", networkJob.transportOrProtocolLabel())
        assertEquals("البروتوكول", networkJob.transportOrProtocolLabelAr())

        val legacyJob = job(protocolUsed = "LPD", transport = null)
        assertEquals(
            "a row with no recorded transport shows its protocol, as before",
            "LPD",
            legacyJob.transportOrProtocolLabel()
        )
        assertEquals("البروتوكول", legacyJob.transportOrProtocolLabelAr())
    }

    private fun job(protocolUsed: String, transport: String?) = PrintJob(
        printerName = "test printer",
        printerIp = "192.168.1.50",
        documentName = "doc",
        protocolUsed = protocolUsed,
        transport = transport
    )
}
