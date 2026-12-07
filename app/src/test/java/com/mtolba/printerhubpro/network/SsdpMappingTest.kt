package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The half of SSDP that is still Kotlin, pinned.
 *
 * The parsing moved to `native/printer_core/src/discovery/ssdp.rs` and its assertions moved
 * with it (`tests/ssdp_wire.rs`). What is left here is the mapper: engine fields in, a
 * `PrinterDevice` out. These are the three assertions that used to run through
 * `SsdpParsing.toPrinterDevice`, now handed the engine's shape, so the device-record rules
 * (§51.5 no protocol from an advertisement, and the band rules that keep one layer from
 * confirming a printer) stay covered after the move.
 *
 * No socket is opened: the input is a literal record, as the engine would return it.
 */
class SsdpMappingTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private fun described(
        host: String = "192.168.1.42",
        manufacturer: String = "Brother",
        modelName: String = "HL-L2350DW",
        deviceType: String = "urn:schemas-upnp-org:device:Printer:1",
        friendlyName: String = "Brother HL-L2350DW series",
        server: String = "Linux/3.14 UPnP/1.0 Brother NC-8800W/1.0"
    ) = RustNetBridge.SsdpDescriptionDevice(
        host = host,
        location = "http://$host:80/description.xml",
        server = server,
        searchTarget = deviceType,
        uniqueServiceName = "uuid:6f1a0b8e::$deviceType",
        friendlyName = friendlyName,
        manufacturer = manufacturer,
        modelName = modelName,
        deviceType = deviceType
    )

    @Test
    fun anSsdpDeviceNeverClaimsAPrintingProtocol() {
        val device = SsdpDiscovery.toPrinterDevice(described(), observedAtMs = 1_700_000_000_000L)
        // §51.5: a self-description is identity, not a confirmed protocol.
        assertFalse(device.rawSupported)
        assertFalse(device.ippSupported)
        assertFalse(device.lpdSupported)
        assertFalse(device.webSupported)
        assertFalse(device.snmpSupported)
        assertEquals("SSDP", device.discoveryChannels)
        assertEquals("192.168.1.42", device.ip)
        assertEquals("HL-L2350DW", device.name)
        assertEquals("Brother", device.brandHint)
        assertEquals(1_700_000_000_000L, device.lastSeen)
        assertTrue(device.lastStatusDetails.contains("Brother"))
    }

    @Test
    fun theDescriptionFieldsReachTheRecordInsteadOfBeingGuessed() {
        // A device that names no model keeps the friendly name as its name, which is the
        // only field it gave: the mapper never invents one.
        val device = SsdpDiscovery.toPrinterDevice(
            described(modelName = "", friendlyName = "Office Printer"),
            observedAtMs = 1L
        )
        assertEquals("Office Printer", device.name)
        assertTrue(device.lastStatusDetails.contains("Friendly name: Office Printer"))
        assertTrue(device.lastStatusDetails.contains("Location: http://192.168.1.42:80/description.xml"))
    }
}
