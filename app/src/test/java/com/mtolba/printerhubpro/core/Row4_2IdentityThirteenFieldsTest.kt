package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.flutter.DeviceIdentityBridgeShapes
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §4.2: the eight identity fields the app stored and never showed. Each one is `{value, source}`
 * or null, the source is always the device's own answer, and a field the printer never reported
 * stays null - the card then says "not reported by this device". Model and serial are the two
 * where a guess would look convincing, so they get their own guards here.
 */
class Row4_2IdentityThirteenFieldsTest {

    private fun device(
        reportedDeviceId: String = "",
        modelHint: String = "",
        modelHintInferred: String = "",
        catalogModelName: String = "",
        serialHint: String = "",
        macHint: String = "",
        mdnsName: String = "",
        hostName: String = "",
        connectionType: String = "",
        webTitle: String = "",
        ip: String = ""
    ) = PrinterDevice(
        name = "Printer",
        ip = ip,
        modelHint = modelHint,
        modelHintInferred = modelHintInferred,
        catalogModelName = catalogModelName,
        serialHint = serialHint,
        macHint = macHint,
        mdnsName = mdnsName,
        hostName = hostName,
        connectionType = connectionType,
        webTitle = webTitle,
        reportedDeviceId = reportedDeviceId
    )

    @Test
    fun theDeviceIdFillsManufacturerModelSerialAndDescription() {
        val id = DeviceIdentity.from(
            device(reportedDeviceId = "MFG:HP;MDL:LaserJet Pro M404dn;SN:CNB1234567;DESC:HP LaserJet Pro M404dn;")
        )
        assertEquals("HP", id.manufacturer?.value)
        assertEquals("LaserJet Pro M404dn", id.model?.value)
        assertEquals("CNB1234567", id.serial?.value)
        assertEquals("HP LaserJet Pro M404dn", id.description?.value)
        assertTrue("the manufacturer names the evidence", id.manufacturer!!.source.contains("MFG:HP"))
        assertTrue("the serial names the evidence", id.serial!!.source.contains("SN:CNB1234567"))
    }

    @Test
    fun anInferredModelIsNotAModel() {
        // A model read off a catalog or a web page is the app's guess at what the box is. The card
        // must say "not reported" instead of printing a model the printer never claimed.
        val id = DeviceIdentity.from(
            device(
                modelHintInferred = "LaserJet Pro M404dn",
                catalogModelName = "HP LaserJet Pro M404dn",
                modelHint = ""
            )
        )
        assertNull(id.model)
    }

    @Test
    fun theModelTheDeviceReportedIsUsed() {
        val id = DeviceIdentity.from(device(modelHint = "HP LaserJet Pro M404dn"))
        assertEquals("HP LaserJet Pro M404dn", id.model?.value)
        assertTrue(id.model!!.source.contains("the model the device reported"))
    }

    @Test
    fun aBlankSerialIsNotASerial() {
        val id = DeviceIdentity.from(device(serialHint = "   "))
        assertNull(id.serial)
    }

    @Test
    fun theSnmpSerialIsUsedAndSaysSo() {
        val id = DeviceIdentity.from(device(serialHint = "CNB1234567"))
        assertEquals("CNB1234567", id.serial?.value)
        assertTrue(id.serial!!.source.contains("SNMP"))
    }

    @Test
    fun aMacThatIsNotAMacIsNotShown() {
        assertNull(DeviceIdentity.from(device(macHint = "unknown")).macAddress)
        assertNull(DeviceIdentity.from(device(macHint = "192.168.1.9")).macAddress)
        assertEquals(
            "00:1B:78:AA:BB:CC",
            DeviceIdentity.from(device(macHint = "00-1b-78-aa-bb-cc")).macAddress?.value
        )
    }

    @Test
    fun aHandTypedRowReportsNoConnectionType() {
        // "يدوي" is the user typing the address in. That is not the device saying anything, so the
        // field stays null rather than presenting the user's own entry as the printer's answer.
        assertNull(DeviceIdentity.from(device(connectionType = "يدوي")).connectionType)
        assertNull(DeviceIdentity.from(device(connectionType = "Manual")).connectionType)
        assertEquals(
            "شبكة",
            DeviceIdentity.from(device(connectionType = "شبكة")).connectionType?.value
        )
    }

    @Test
    fun theHostNameIsTheNameTheDeviceAdvertises() {
        val mdns = DeviceIdentity.from(device(mdnsName = "HP-LaserJet-9F2A", hostName = "printer.local"))
        assertEquals("HP-LaserJet-9F2A", mdns.hostName?.value)
        assertTrue(mdns.hostName!!.source.contains("mDNS"))

        val hostOnly = DeviceIdentity.from(device(hostName = "printer.local"))
        assertEquals("printer.local", hostOnly.hostName?.value)
        // The row cannot say whether this was the device's sysName or a reverse-DNS name, so the
        // source says both instead of picking the flattering one.
        assertTrue(hostOnly.hostName!!.source.contains("reverse DNS"))
    }

    @Test
    fun theIpIsShownAndItsSourceIsTheAppNotThePrinter() {
        val id = DeviceIdentity.from(device(ip = "192.168.1.9"))
        assertEquals("192.168.1.9", id.ipAddress?.value)
        assertTrue(id.ipAddress!!.source.contains("this app reached"))
    }

    @Test
    fun theBridgeCarriesThirteenKeysAndEveryValueHasASource() {
        val payload = DeviceIdentityBridgeShapes.payload(
            DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY,
            device(
                reportedDeviceId = "MFG:HP;MDL:LaserJet Pro M404dn;SN:CNB1234567",
                macHint = "00:1b:78:aa:bb:cc",
                connectionType = "شبكة",
                ip = "192.168.1.9"
            )
        )
        @Suppress("UNCHECKED_CAST")
        val map = payload as Map<String, Any?>
        val expected = listOf(
            "firmware", "technology", "colour", "multifunction", "deviceType",
            "manufacturer", "model", "serial", "description",
            "macAddress", "hostName", "connectionType", "ipAddress"
        )
        assertEquals("thirteen fields plus isEmpty", 14, map.size)
        for (key in expected) {
            assertTrue("payload carries $key", map.containsKey(key))
            val field = map[key] ?: continue
            @Suppress("UNCHECKED_CAST")
            val entry = field as Map<String, Any>
            assertTrue("$key has a value", (entry["value"] as String).isNotEmpty())
            assertTrue("$key names its evidence", (entry["source"] as String).isNotEmpty())
        }
        assertEquals(false, map["isEmpty"])
        assertNotNull(map["serial"])
    }

    @Test
    fun aDeviceThatReportedNothingShowsNothing() {
        val id = DeviceIdentity.from(device())
        assertTrue(id.isEmpty)
        @Suppress("UNCHECKED_CAST")
        val map = DeviceIdentityBridgeShapes.payload(
            DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY,
            device()
        ) as Map<String, Any?>
        for (key in listOf("manufacturer", "model", "serial", "description", "macAddress", "hostName", "connectionType", "ipAddress")) {
            assertNull("$key must be null, not an empty string", map[key])
        }
        @Suppress("UNCHECKED_CAST")
        val lines = DeviceIdentityBridgeShapes.payload(
            DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY_EXPLANATION,
            device()
        ) as List<String>
        assertTrue("nothing proven, nothing to explain", lines.isEmpty())
    }

    @Test
    fun theExplanationNamesEveryProvenIdentityField() {
        @Suppress("UNCHECKED_CAST")
        val lines = DeviceIdentityBridgeShapes.payload(
            DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY_EXPLANATION,
            device(
                reportedDeviceId = "MFG:HP;MDL:LaserJet Pro M404dn;SN:CNB1234567",
                macHint = "00:1b:78:aa:bb:cc",
                ip = "192.168.1.9"
            )
        ) as List<String>
        val text = lines.joinToString("\n")
        assertTrue(text.contains("manufacturer HP"))
        assertTrue(text.contains("model LaserJet Pro M404dn"))
        assertTrue(text.contains("serial CNB1234567"))
        assertTrue(text.contains("MAC address 00:1B:78:AA:BB:CC"))
        assertTrue(text.contains("IP address 192.168.1.9"))
        assertFalse("an unreported field gets no line", text.contains("connection type"))
    }
}
