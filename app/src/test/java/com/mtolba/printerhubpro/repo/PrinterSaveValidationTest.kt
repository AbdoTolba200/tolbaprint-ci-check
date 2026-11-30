package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * I-1 (spec §3): discovery candidates that are notices / pseudo-IP placeholders /
 * non-routable rows must never become saved printers. These tests pin the pure
 * [PrinterSaveValidation] rules that the save path (Flutter discovery loop AND
 * PrinterRepository.saveDiscoveredPrinter defensively) enforces.
 */
class PrinterSaveValidationTest {

    private fun printer(
        name: String = "Candidate",
        ip: String = "192.168.1.50",
        category: String = "عام",
        connectionAddress: String = "",
        endpointHost: String = "192.168.1.50",
        endpointPort: Int = 631,
        ippSupported: Boolean = true
    ): PrinterDevice = PrinterDevice(
        name = name,
        ip = ip,
        category = category,
        connectionAddress = connectionAddress,
        endpointHost = endpointHost,
        endpointPort = endpointPort,
        ippSupported = ippSupported
    )

    @Test
    fun `notice category is rejected`() {
        val verdict = PrinterSaveValidation.validate(
            printer(name = "LAN discovery notice", category = "Notice")
        )
        assertFalse(verdict.allowed)
        assertTrue(verdict.reason.isNotBlank())
    }

    @Test
    fun `pseudo 10_255 ip is rejected`() {
        val verdict = PrinterSaveValidation.validate(
            printer(ip = "10.255.77.21", category = "Discovered")
        )
        assertFalse(verdict.allowed)
    }

    @Test
    fun `placeholder 0_0_0_0 ip is rejected`() {
        val verdict = PrinterSaveValidation.validate(
            printer(ip = "0.0.0.0", category = "Discovered")
        )
        assertFalse(verdict.allowed)
    }

    @Test
    fun `blank ip is rejected`() {
        val verdict = PrinterSaveValidation.validate(
            printer(ip = "  ", category = "Discovered")
        )
        assertFalse(verdict.allowed)
    }

    @Test
    fun `usb style row with pseudo ip and physical identity is accepted`() {
        // Real shape of AndroidDiscoveryTools USB rows: category Discovered,
        // pseudo ip, usb: connectionAddress, no resolved endpoint.
        val verdict = PrinterSaveValidation.validate(
            printer(
                name = "USB Printer 04F9:0028",
                ip = "10.255.3.9",
                category = "Discovered",
                connectionAddress = "usb:1233:40:11",
                endpointHost = "",
                endpointPort = 0,
                ippSupported = false
            ).copy(connectionType = "USB", discoveryChannels = "USB")
        )
        assertTrue(verdict.allowed)
    }

    @Test
    fun `bluetooth style row with pseudo ip and mac identity is accepted`() {
        val verdict = PrinterSaveValidation.validate(
            printer(
                name = "Bluetooth Printer",
                ip = "10.255.9.11",
                category = "Discovered",
                connectionAddress = "AA:BB:CC:DD:EE:FF",
                endpointHost = "",
                endpointPort = 0,
                ippSupported = false
            ).copy(connectionType = "Bluetooth", discoveryChannels = "BLUETOOTH")
        )
        assertTrue(verdict.allowed)
    }

    @Test
    fun `connectionAddress only pseudo entry without endpoint or protocol is rejected`() {
        val verdict = PrinterSaveValidation.validate(
            printer(
                ip = "",
                connectionAddress = "bt:AA:BB:CC:DD:EE",
                endpointHost = "",
                endpointPort = 0,
                ippSupported = false
            )
        )
        assertFalse(verdict.allowed)
    }

    @Test
    fun `real network printer is preserved`() {
        val verdict = PrinterSaveValidation.validate(printer())
        assertTrue(verdict.allowed)
        assertEquals("", verdict.reason)
    }

    @Test
    fun `real printer without protocol claim but with endpoint is preserved`() {
        // A confirmed endpoint host is enough identity even before any protocol probe.
        val verdict = PrinterSaveValidation.validate(
            printer(ippSupported = false, endpointPort = 9100)
        )
        assertTrue(verdict.allowed)
    }

    // ---- isPseudoIp shape ----

    @Test
    fun `isPseudoIp matches only the 10_255 dotted pattern`() {
        assertTrue(PrinterSaveValidation.isPseudoIp("10.255.1.2"))
        assertTrue(PrinterSaveValidation.isPseudoIp(" 10.255.250.7 "))
        assertFalse(PrinterSaveValidation.isPseudoIp("10.254.1.2"))
        assertFalse(PrinterSaveValidation.isPseudoIp("110.255.1.2"))
        assertFalse(PrinterSaveValidation.isPseudoIp("10.255.x.y"))
        assertFalse(PrinterSaveValidation.isPseudoIp("10.255.1"))
        assertFalse(PrinterSaveValidation.isPseudoIp(""))
    }

    // ---- rename validation (I-4) ----

    @Test
    fun `rename name must be non blank and at most 80 chars`() {
        assertTrue(PrinterSaveValidation.validateNewName("طابعة المكتب").allowed)
        assertTrue(PrinterSaveValidation.validateNewName("  spaced  ").allowed)
        assertFalse(PrinterSaveValidation.validateNewName("    ").allowed)
        assertFalse(PrinterSaveValidation.validateNewName("x".repeat(81)).allowed)
        assertTrue(PrinterSaveValidation.validateNewName("x".repeat(80)).allowed)
    }
}
