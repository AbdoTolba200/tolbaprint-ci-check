package com.mtolba.printerhubpro.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.x: a model name must never resolve as a host.
 *
 * The emulator run reported the picture candidates as "http://TolbaPrint Lab LP-100/favicon.ico", and
 * the same value reached the IPP dial path: the sweep stored the SNMP sysName in endpointHost, which
 * endpointHostResolved() returned ahead of the address. Written against the real signatures; compiled
 * and run by CI, not by the author.
 */
class EndpointHostResolvedTest {

    @Test
    fun `a model stored as the endpoint host does not resolve as a host`() {
        val printer = PrinterDevice(
            id = "p1",
            name = "TolbaPrint Lab LP-100",
            ip = "10.0.2.2",
            endpointHost = "TolbaPrint Lab LP-100",
            hostName = "TolbaPrint Lab LP-100",
            ippSupported = true,
            endpointPort = 631
        )
        assertEquals("10.0.2.2", printer.endpointHostResolved())
        assertEquals("http://10.0.2.2:631/", printer.resolvedIppUrl())
    }

    @Test
    fun `an address the device answered on still wins over nothing`() {
        val printer = PrinterDevice(id = "p2", name = "Lab", ip = "10.0.2.2")
        assertEquals("10.0.2.2", printer.endpointHostResolved())
    }

    @Test
    fun `a hostname the device answered on is still a host`() {
        val printer = PrinterDevice(
            id = "p3",
            name = "Lab",
            ip = "10.0.2.2",
            endpointHost = "lp100.local"
        )
        assertEquals("lp100.local", printer.endpointHostResolved())
    }

    @Test
    fun `a hostname in the display field is used when the endpoint host is empty`() {
        val printer = PrinterDevice(
            id = "p4",
            name = "Lab",
            ip = "10.0.2.2",
            endpointHost = "",
            hostName = "lp100.local"
        )
        assertEquals("lp100.local", printer.endpointHostResolved())
    }

    @Test
    fun `no address and no host leaves nothing to resolve`() {
        val printer = PrinterDevice(
            id = "p5",
            name = "TolbaPrint Lab LP-100",
            ip = "",
            endpointHost = "TolbaPrint Lab LP-100",
            hostName = "TolbaPrint Lab LP-100"
        )
        assertEquals("", printer.endpointHostResolved())
    }

    @Test
    fun `host shape is one rule`() {
        assertTrue(HostShape.isHostShaped("10.0.2.2"))
        assertTrue(HostShape.isHostShaped("lp100.local"))
        assertTrue(HostShape.isHostShaped("fe80::1"))
        assertFalse(HostShape.isHostShaped("TolbaPrint Lab LP-100"))
        assertFalse(HostShape.isHostShaped("10.0.2.2:631"))
        assertFalse(HostShape.isHostShaped(""))
        assertFalse(HostShape.isHostShaped("printer/ipp"))
        assertEquals("[fe80::1]", HostShape.urlHost("fe80::1"))
    }
}
