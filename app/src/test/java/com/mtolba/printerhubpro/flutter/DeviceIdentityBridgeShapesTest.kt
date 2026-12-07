package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.DeviceIdentity
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §4.2: the bridge returns a value and its evidence, or nothing at all. A device that has proven
 * nothing gets an empty map entry set and an empty explanation, never a filled-in default.
 */
class DeviceIdentityBridgeShapesTest {

    private fun device(
        modelHint: String = "",
        lastStatusDetails: String = "",
        capabilitiesJson: String = "",
        ippSupported: Boolean = false
    ) = PrinterDevice(
        name = "Printer",
        ip = "192.168.1.9",
        modelHint = modelHint,
        lastStatusDetails = lastStatusDetails,
        capabilitiesJson = capabilitiesJson,
        ippSupported = ippSupported
    )

    @Test
    fun onlyTheTwoIdentityMethodsAreHandled() {
        assertTrue(DeviceIdentityBridgeShapes.handles(DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY))
        assertTrue(
            DeviceIdentityBridgeShapes.handles(DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY_EXPLANATION)
        )
        assertFalse(DeviceIdentityBridgeShapes.handles("getDeviceClassifications"))
        assertFalse(DeviceIdentityBridgeShapes.handles(""))
    }

    @Test
    fun anUnknownMethodReturnsNothing() {
        assertNull(DeviceIdentityBridgeShapes.payload("setSomethingElse", device()))
    }

    @Test
    fun thePayloadIsAMapOfValueAndSource() {
        val payload = DeviceIdentityBridgeShapes.payload(
            DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY,
            device(modelHint = "HP LaserJet Pro M404dn", lastStatusDetails = "firmware 20230417")
        )
        @Suppress("UNCHECKED_CAST")
        val map = payload as Map<String, Any?>
        assertEquals(false, map["isEmpty"])
        @Suppress("UNCHECKED_CAST")
        val technology = map["technology"] as Map<String, Any>
        assertEquals(DeviceIdentity.LASER, technology["value"])
        assertTrue((technology["source"] as String).contains("laserjet"))
    }

    @Test
    fun aDeviceWithNothingProvenExplainsNothing() {
        // The IP address counts as a known field since §4.2's eight were added, so a device that
        // has proven nothing must also have no address here.
        val bare = device().copy(ip = "")
        @Suppress("UNCHECKED_CAST")
        val map = DeviceIdentityBridgeShapes.payload(
            DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY,
            bare
        ) as Map<String, Any?>
        assertEquals(true, map["isEmpty"])
        assertNull(map["firmware"])

        val lines = DeviceIdentityBridgeShapes.payload(
            DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY_EXPLANATION,
            bare
        )
        @Suppress("UNCHECKED_CAST")
        assertEquals(emptyList<String>(), lines as List<String>)
    }

    @Test
    fun everyProvenFieldGetsOneLineThatNamesItsEvidence() {
        val lines = DeviceIdentityBridgeShapes.payload(
            DeviceIdentityBridgeShapes.METHOD_GET_DERIVED_IDENTITY_EXPLANATION,
            device(
                modelHint = "HP Color LaserJet Pro M479fdw",
                capabilitiesJson = "RAW | IPP | eSCL /eSCL/ScannerCapabilities",
                ippSupported = true
            )
        )
        @Suppress("UNCHECKED_CAST")
        val text = (lines as List<String>).joinToString("\n")
        assertTrue(text.contains("technology LASER"))
        assertTrue(text.contains("colour COLOR"))
        assertTrue(text.contains("device type MFP"))
        assertTrue("every line names evidence", text.contains("— "))
    }
}
