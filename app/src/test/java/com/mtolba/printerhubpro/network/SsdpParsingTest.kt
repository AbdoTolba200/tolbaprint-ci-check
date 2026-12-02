package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §3.1 (SSDP discovery method) and §51.11 (SSDP as an identification layer).
 * Every rule here runs without a socket, which is why the parsing lives in its own object.
 */
class SsdpParsingTest {

    private val printerResponse = """
        HTTP/1.1 200 OK
        CACHE-CONTROL: max-age=1800
        LOCATION: http://192.168.1.42:80/description.xml
        SERVER: Linux/3.14 UPnP/1.0 Brother NC-8800W/1.0
        ST: urn:schemas-upnp-org:device:Printer:1
        USN: uuid:6f1a0b8e::urn:schemas-upnp-org:device:Printer:1
    """.trimIndent()

    private val printerXml = """
        <?xml version="1.0"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <device>
            <deviceType>urn:schemas-upnp-org:device:Printer:1</deviceType>
            <friendlyName>Brother HL-L2350DW series</friendlyName>
            <manufacturer>Brother</manufacturer>
            <modelName>HL-L2350DW</modelName>
          </device>
        </root>
    """.trimIndent()

    @Test
    fun searchResponseKeepsTheFourHeadersThatMatter() {
        val announcement = SsdpParsing.parseSearchResponse(printerResponse)
        assertEquals("http://192.168.1.42:80/description.xml", announcement?.location)
        assertEquals("urn:schemas-upnp-org:device:Printer:1", announcement?.searchTarget)
        assertTrue(announcement!!.server.contains("Brother"))
        assertTrue(announcement.uniqueServiceName.startsWith("uuid:6f1a0b8e"))
    }

    @Test
    fun non200AndLocationlessResponsesAreDropped() {
        assertNull(SsdpParsing.parseSearchResponse("NOTIFY * HTTP/1.1\nHOST: 239.255.255.250:1900"))
        assertNull(SsdpParsing.parseSearchResponse("HTTP/1.1 404 Not Found\nLOCATION: http://192.168.1.9/x.xml"))
        assertNull(SsdpParsing.parseSearchResponse("HTTP/1.1 200 OK\nST: ssdp:all"))
        assertNull(SsdpParsing.parseSearchResponse(""))
    }

    @Test
    fun hostOfDropsPortPathAndBrackets() {
        assertEquals("192.168.1.42", SsdpParsing.hostOf("http://192.168.1.42:80/description.xml"))
        assertEquals("192.168.1.42", SsdpParsing.hostOf("http://192.168.1.42/description.xml"))
        assertEquals("hp-printer.local", SsdpParsing.hostOf("http://hp-printer.local:8080/d.xml"))
        assertEquals("fe80::1", SsdpParsing.hostOf("http://[fe80::1]:49152/d.xml"))
    }

    @Test
    fun descriptionFieldsComeOutWithoutTheirTags() {
        val description = SsdpParsing.parseDescription(printerXml)
        assertEquals("Brother HL-L2350DW series", description.friendlyName)
        assertEquals("Brother", description.manufacturer)
        assertEquals("HL-L2350DW", description.modelName)
        assertEquals("urn:schemas-upnp-org:device:Printer:1", description.deviceType)
    }

    @Test
    fun cdataWrappedNamesAreUnwrapped() {
        val xml = "<device><friendlyName><![CDATA[HP OfficeJet Pro 9010]]></friendlyName></device>"
        assertEquals("HP OfficeJet Pro 9010", SsdpParsing.parseDescription(xml).friendlyName)
    }

    @Test
    fun missingFieldsStayEmptyInsteadOfThrowing() {
        val description = SsdpParsing.parseDescription("<device><manufacturer>Epson</manufacturer></device>")
        assertEquals("Epson", description.manufacturer)
        assertEquals("", description.friendlyName)
        assertEquals("", SsdpParsing.parseDescription("").modelName)
    }

    @Test
    fun printerDeviceTypeIsRecognisedButMediaRendererIsNot() {
        assertTrue(SsdpParsing.isPrinterDeviceType("urn:schemas-upnp-org:device:Printer:1"))
        assertTrue(SsdpParsing.isPrinterDeviceType("urn:schemas-upnp-org:device:PrintBasic:1"))
        assertFalse(SsdpParsing.isPrinterDeviceType("urn:schemas-upnp-org:device:MediaRenderer:1"))
        assertFalse(SsdpParsing.isPrinterDeviceType(""))
    }

    @Test
    fun serverHeaderAloneCanPointAtAPrinter() {
        val unnamed = SsdpDescription(friendlyName = "UPnP device")
        assertTrue(SsdpParsing.looksLikePrinter(unnamed, "Linux/3.14 UPnP/1.0 Brother NC-8800W/1.0"))
        assertFalse(SsdpParsing.looksLikePrinter(unnamed, "Linux/4.9 UPnP/1.0 MiniDLNA/1.1"))
    }

    @Test
    fun descriptionIsOnlyFetchedFromTheLocalNetwork() {
        assertTrue(SsdpParsing.isFetchableLocation("http://192.168.1.42:80/description.xml"))
        assertTrue(SsdpParsing.isFetchableLocation("http://printer.local/d.xml"))
        assertFalse(SsdpParsing.isFetchableLocation("http://8.8.8.8/description.xml"))
        assertFalse(SsdpParsing.isFetchableLocation("http://localhost:8080/d.xml"))
        assertFalse(SsdpParsing.isFetchableLocation("ftp://192.168.1.42/description.xml"))
        assertFalse(SsdpParsing.isFetchableLocation("file:///etc/passwd"))
    }

    @Test
    fun ssdpNeverClaimsAPrintingProtocol() {
        val device = SsdpParsing.toPrinterDevice(
            SsdpDevice(
                host = "192.168.1.42",
                announcement = SsdpAnnouncement(
                    location = "http://192.168.1.42:80/description.xml",
                    searchTarget = "urn:schemas-upnp-org:device:Printer:1",
                    server = "Linux/3.14 UPnP/1.0 Brother NC-8800W/1.0"
                ),
                description = SsdpParsing.parseDescription(printerXml)
            ),
            observedAtMs = 1_700_000_000_000L
        )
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
    fun aDescribedPrinterIsNeverConfirmedFromOneLayer() {
        val device = SsdpParsing.toPrinterDevice(
            SsdpDevice(
                host = "192.168.1.42",
                announcement = SsdpAnnouncement(location = "http://192.168.1.42/description.xml"),
                description = SsdpParsing.parseDescription(printerXml)
            ),
            observedAtMs = 1L
        )
        val band = DiscoveryFingerprint.bandOf(device.diagnosticsJson)
        assertEquals(DeviceBand.PRINTER_CANDIDATE, band)
        assertEquals("جهاز محتمل", device.deviceKind)
        assertTrue(device.healthSummary.contains("جهاز محتمل"))
    }

    @Test
    fun aMediaRendererThatAnswersSsdpIsNotPresentedAsAPrinter() {
        val device = SsdpParsing.toPrinterDevice(
            SsdpDevice(
                host = "192.168.1.50",
                announcement = SsdpAnnouncement(location = "http://192.168.1.50/description.xml"),
                description = SsdpDescription(
                    friendlyName = "Living Room TV",
                    manufacturer = "Samsung",
                    modelName = "UE55",
                    deviceType = "urn:schemas-upnp-org:device:MediaRenderer:1"
                )
            ),
            observedAtMs = 1L
        )
        val band = DiscoveryFingerprint.bandOf(device.diagnosticsJson)
        assertEquals(DeviceBand.UNKNOWN_DEVICE, band)
        assertEquals("جهاز غير معروف", device.deviceKind)
        assertEquals("لا بروتوكول طباعة مؤكد", device.serviceSummary)
    }
}
