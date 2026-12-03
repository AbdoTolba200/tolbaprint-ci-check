package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §51.11: the SSDP answer gives the device type, and the description gives the manufacturer
 * and model name. The datagrams and the XML here are written out by hand in the shape the
 * protocol uses, so the expected values are literals and not values the code under test
 * produced.
 */
class SsdpReaderTest {

    private val printerResponse = "HTTP/1.1 200 OK\r\n" +
        "CACHE-CONTROL: max-age=1800\r\n" +
        "LOCATION: http://192.168.1.42:80/description.xml\r\n" +
        "SERVER: HP/1.0 UPnP/1.1 Printer/1.0\r\n" +
        "ST: urn:schemas-upnp-org:device:Printer:1\r\n" +
        "USN: uuid:11111111-2222-3333-4444-555555555555::urn:schemas-upnp-org:device:Printer:1\r\n" +
        "\r\n"

    @Test
    fun aPrinterAnswerGivesItsDeviceTypeAndHost() {
        val device = SsdpReader.parseResponse(printerResponse)!!
        assertEquals("Printer", device.deviceType)
        assertEquals("192.168.1.42", device.host)
        assertTrue(device.location.endsWith("/description.xml"))
    }

    @Test
    fun aPacketThatIsNotAnSsdpAnswerIsNotADevice() {
        assertNull(SsdpReader.parseResponse("hello"))
        assertNull(SsdpReader.parseResponse("HTTP/1.1 404 Not Found\r\nLOCATION: http://192.168.1.9/x\r\n"))
    }

    @Test
    fun withoutALocationTheSourceAddressIsUsedAndNoHostMeansNoDevice() {
        val noLocation = "HTTP/1.1 200 OK\r\nST: urn:schemas-upnp-org:device:Printer:1\r\n\r\n"
        assertEquals("192.168.1.77", SsdpReader.parseResponse(noLocation, fromHost = "192.168.1.77")!!.host)
        assertNull(SsdpReader.parseResponse(noLocation))
    }

    @Test
    fun aNotifyWithoutAStatusLineIsStillAHeaderBlock() {
        val notify = "NOTIFY * HTTP/1.1\r\nLOCATION: http://10.0.0.5:631/desc.xml\r\nNT: urn:schemas-upnp-org:device:Printer:1\r\n\r\n"
        assertEquals("10.0.0.5", SsdpReader.parseResponse(notify)!!.host)
    }

    @Test
    fun theDescriptionGivesManufacturerAndModelName() {
        val xml = """
            <?xml version="1.0"?>
            <root><device>
              <manufacturer>Brother Industries</manufacturer>
              <modelName>HL-L2350DW series</modelName>
              <deviceType>urn:schemas-upnp-org:device:Printer:1</deviceType>
            </device></root>
        """.trimIndent()
        val (manufacturer, model) = SsdpReader.identityFromDescription(xml)
        assertEquals("Brother Industries", manufacturer)
        assertEquals("HL-L2350DW series", model)
    }

    @Test
    fun aMissingModelNameFallsBackToTheModelNumberAndAnAbsentElementIsEmpty() {
        val xml = "<root><device><manufacturer>Canon Inc.</manufacturer><modelNumber>MF743Cdw</modelNumber></device></root>"
        assertEquals("Canon Inc." to "MF743Cdw", SsdpReader.identityFromDescription(xml))
        assertEquals("" to "", SsdpReader.identityFromDescription("<root><device/></root>"))
    }

    @Test
    fun escapedTextInTheDescriptionIsUnescaped() {
        val xml = "<root><device><manufacturer>HP &amp; Co</manufacturer><modelName>LaserJet &quot;Pro&quot;</modelName></device></root>"
        assertEquals("HP & Co" to "LaserJet \"Pro\"", SsdpReader.identityFromDescription(xml))
    }

    @Test
    fun theSearchRequestIsAReadOnlyDiscoveryRequest() {
        val request = String(SsdpReader.searchRequest(), Charsets.US_ASCII)
        assertTrue(request.startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue(request.contains("MAN: \"ssdp:discover\""))
        assertTrue(request.endsWith("\r\n\r\n"))
    }
}
