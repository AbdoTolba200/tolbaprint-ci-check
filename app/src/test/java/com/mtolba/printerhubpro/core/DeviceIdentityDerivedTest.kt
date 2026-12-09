package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §4.2: the identity fields are derived from evidence the device produced, and a field with no
 * evidence stays unknown. The expected values below are literals, not values the code under
 * test produced for itself.
 */
class DeviceIdentityDerivedTest {

    private fun device(
        modelHint: String = "",
        brandHint: String = "",
        supportedColorModes: String = "",
        capabilitiesJson: String = "",
        lastStatusDetails: String = "",
        webServer: String = "",
        ippSupported: Boolean = false,
        rawSupported: Boolean = false
    ) = PrinterDevice(
        name = "Printer",
        ip = "192.168.1.9",
        brandHint = brandHint,
        modelHint = modelHint,
        supportedColorModes = supportedColorModes,
        capabilitiesJson = capabilitiesJson,
        lastStatusDetails = lastStatusDetails,
        webServer = webServer,
        ippSupported = ippSupported,
        rawSupported = rawSupported
    )

    @Test
    fun aDeviceWithNothingProvenHasAnEmptyIdentity() {
        // §4.2: the IP address is one of the thirteen fields now, and this fixture's address is
        // real, so "nothing proven" needs a device the app cannot even place.
        val identity = DeviceIdentity.from(device().copy(ip = ""))
        assertTrue(identity.isEmpty)
        assertNull(identity.firmware)
        assertNull(identity.technology)
        assertNull(identity.colour)
        assertNull(identity.multifunction)
        assertNull(identity.deviceType)
    }

    @Test
    fun firmwareComesFromTheDevicesOwnText() {
        val identity = DeviceIdentity.from(
            device(lastStatusDetails = "HP LaserJet Pro M404dn; FW VERSION=20230417; SNMP v1")
        )
        assertEquals("20230417", identity.firmware?.value)
        assertTrue(identity.firmware!!.source.contains("FW VERSION=20230417"))
    }

    @Test
    fun aModelNumberIsNotAFirmwareVersion() {
        val identity = DeviceIdentity.from(
            device(lastStatusDetails = "Model 404dn serial 12345; toner 40%")
        )
        assertNull("no firmware word in the text, so no firmware claim", identity.firmware)
    }

    @Test
    fun laserAndInkjetComeFromTheVendorsOwnFamilyNames() {
        assertEquals(
            DeviceIdentity.LASER,
            DeviceIdentity.from(device(modelHint = "HP LaserJet Pro M404dn")).technology?.value
        )
        assertEquals(
            DeviceIdentity.INKJET,
            DeviceIdentity.from(device(modelHint = "Epson EcoTank L3250")).technology?.value
        )
        assertEquals(
            DeviceIdentity.INKJET,
            DeviceIdentity.from(device(modelHint = "HP OfficeJet Pro 9015")).technology?.value
        )
    }

    @Test
    fun aModelOutsideTheKnownFamiliesStaysUnknown() {
        val identity = DeviceIdentity.from(device(modelHint = "Mystery Box 9000"))
        assertNull("the family is not in the table, so the technology is not claimed", identity.technology)
    }

    @Test
    fun colourComesFromTheReportedColourModesFirst() {
        val colour = DeviceIdentity.from(device(supportedColorModes = "color,monochrome"))
        assertEquals(DeviceIdentity.COLOUR, colour.colour?.value)
        assertTrue(colour.colour!!.source.contains("color,monochrome"))

        val mono = DeviceIdentity.from(device(supportedColorModes = "monochrome"))
        assertEquals(DeviceIdentity.MONOCHROME, mono.colour?.value)
    }

    @Test
    fun aColourModelNameIsColourEvenWithoutReportedModes() {
        val identity = DeviceIdentity.from(device(modelHint = "HP Color LaserJet Pro M479fdw"))
        assertEquals(DeviceIdentity.COLOUR, identity.colour?.value)
        assertEquals(DeviceIdentity.LASER, identity.technology?.value)
    }

    @Test
    fun multifunctionNeedsAScanningService() {
        val identity = DeviceIdentity.from(
            device(
                modelHint = "HP Color LaserJet Pro M479fdw",
                capabilitiesJson = "RAW | IPP | eSCL /eSCL/ScannerCapabilities"
            )
        )
        assertEquals("true", identity.multifunction?.value)
        assertEquals(DeviceIdentity.MFP, identity.deviceType?.value)
    }

    @Test
    fun aPrinterThatHasNotShownScanningIsNotMultifunction() {
        val identity = DeviceIdentity.from(device(modelHint = "Brother HL-L2350DW", ippSupported = true))
        assertNull("no scanning service was seen, so multifunction is not claimed", identity.multifunction)
        assertEquals(DeviceIdentity.PRINTER, identity.deviceType?.value)
    }

    @Test
    fun aUscanServiceTypeIsMetadataAndNotAScanCapability() {
        // §51.12: the device advertised _uscan. That is a service type it announced, not a document
        // it served, and the engine treats it as informational for the same reason.
        val identity = DeviceIdentity.from(
            device(ippSupported = true).copy(endpointServiceType = "_ipp._tcp. | _uscan._tcp.")
        )
        assertNull(
            "a _uscan service type is metadata, not a capability the app observed",
            identity.multifunction
        )
        assertEquals(DeviceIdentity.PRINTER, identity.deviceType?.value)
    }

    @Test
    fun aDeviceNamedScannerIsNotMultifunction() {
        // §51.12: "scanner" in a name is a word someone chose. The app does not turn it into a
        // capability, and it does not turn it into a device type either.
        val identity = DeviceIdentity.from(device(modelHint = "Office Scanner 9000", ippSupported = true))
        assertNull("a name is not a capability", identity.multifunction)
        assertEquals(DeviceIdentity.PRINTER, identity.deviceType?.value)
    }

    @Test
    fun aCapabilityDocumentTheDeviceServedMakesItMultifunction() {
        // The proof §51.12 asks for: an eSCL document answered on a port that proved HTTP, which
        // the port book records with the path that answered.
        val identity = DeviceIdentity.from(
            device(
                ippSupported = true,
                lastStatusDetails = "Port answers: 80 = eSCL /eSCL/ScannerCapabilities"
            )
        )
        assertEquals("true", identity.multifunction?.value)
        assertEquals(DeviceIdentity.MFP, identity.deviceType?.value)
        assertTrue(
            "the source names the answer, not a mention",
            identity.multifunction?.source?.contains("escl") == true
        )
    }

    @Test
    fun aDeviceThatAnsweredNothingAboutItsNameHasNoNameField() {
        // §51.12: there is no DHCP read in the app, and a lease would be a guess about a name
        // rather than a reading of one. A device that said nothing about itself has no name here.
        val identity = DeviceIdentity.from(device(modelHint = "HP LaserJet Pro M404dn"))
        assertNull(identity.hostName)
    }

    @Test
    fun anUnknownDeviceGetsNoDeviceType() {
        val identity = DeviceIdentity.from(device(modelHint = "Mystery Box 9000"))
        assertNull("nothing answered a printing protocol, so no device type", identity.deviceType)
    }

    @Test
    fun theBridgeMapCarriesValueAndSourceForEveryProvenField() {
        val identity = DeviceIdentity.from(
            device(
                modelHint = "HP LaserJet Pro M404dn",
                lastStatusDetails = "firmware 20230417",
                ippSupported = true
            )
        )
        val map = identity.toBridgeMap()
        assertFalse(map["isEmpty"] as Boolean)
        @Suppress("UNCHECKED_CAST")
        val firmware = map["firmware"] as Map<String, Any>
        assertEquals("20230417", firmware["value"])
        assertTrue((firmware["source"] as String).isNotBlank())
        assertNull("no colour evidence, so the field is null rather than a default", map["colour"])
        assertNull(map["multifunction"])
    }
}
