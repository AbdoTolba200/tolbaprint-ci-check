package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 51.9, the half nothing tested: the v3 answer becomes an identity, or it becomes nothing.
 *
 * The wire side of the v3 read is witnessed in Rust (snmp_v3.rs drives the probe against a scripted
 * device). This is the Kotlin mapping that turns that answer into the model the app shows and the
 * fingerprint weighs, and no test drove it. A renamed or emptied field here loses the model of every v3
 * printer with nothing failing, which is the same silent shape the contract test guards by spelling.
 */
class Row51_9SnmpV3IdentityMappingTest {

    /**
     * Mutation that must make it fail: reading the model from sysDescr before hrDeviceDescr, dropping the
     * printer name, or filling sysName, location or serial from a read that never asked for them.
     */
    @Test
    fun `the model is the device description and the rest of the identity is what was answered`() {
        val identity = PrinterNetworkTools.snmpV3IdentityOf(
            mapOf(
                "sysDescr" to "Brother NC-8800W",
                "hrDeviceDescr" to "Brother HL-L2350DW series",
                "prtGeneralPrinterName" to "Office Printer"
            )
        )!!

        assertEquals("Brother HL-L2350DW series", identity.model)
        assertEquals("Brother HL-L2350DW series", identity.hrDeviceDescr)
        assertEquals("Brother NC-8800W", identity.sysDescr)
        assertEquals("Office Printer", identity.printerName)
        // The v3 read asks for three values. Anything else here would be copied from another read.
        assertEquals("", identity.sysName)
        assertEquals("", identity.location)
        assertEquals("", identity.serial)
        assertEquals("", identity.mac)
    }

    /** With no device description, the model is the system description - not an empty string. */
    @Test
    fun `the model falls back to the system description`() {
        val identity = PrinterNetworkTools.snmpV3IdentityOf(mapOf("sysDescr" to "HP LaserJet 1020"))!!

        assertEquals("HP LaserJet 1020", identity.model)
        assertEquals("", identity.hrDeviceDescr)
    }

    /** An answer with no identity values is no identity, not an identity made of blanks. */
    @Test
    fun `an answer that carries nothing is null`() {
        assertNull(PrinterNetworkTools.snmpV3IdentityOf(emptyMap()))
        assertNull(PrinterNetworkTools.snmpV3IdentityOf(mapOf("sysDescr" to "  ", "hrDeviceDescr" to "")))
    }

    /** The capability words come from the identity text itself, and nothing is inferred beyond it. */
    @Test
    fun `capabilities are read from the text and never invented`() {
        val both = PrinterNetworkTools.snmpV3IdentityOf(
            mapOf("sysDescr" to "Brother HL-L2350DW Duplex Color PCL PostScript")
        )!!
        assertEquals("Duplex Color PCL PS", both.capabilities)

        val plain = PrinterNetworkTools.snmpV3IdentityOf(mapOf("sysDescr" to "Generic Printer 1000"))!!
        assertTrue(plain.capabilities, plain.capabilities.isEmpty())
    }
}
