package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurePrintGuardTest {

    private fun decide(
        requested: Boolean = true,
        pin: String = "1234",
        hold: String = "",
        protocol: String = "IPPS",
        encrypted: Boolean = true,
        passwordSupported: Boolean? = true,
        maxPasswordLength: Int = 8,
        holdSupported: Boolean? = true,
        allowCleartext: Boolean = false
    ) = SecurePrintGuard.decide(
        requestedAtSubmit = requested,
        pin = pin,
        holdUntil = hold,
        protocolName = protocol,
        transportEncrypted = encrypted,
        passwordSupported = passwordSupported,
        maxPasswordLength = maxPasswordLength,
        holdSupported = holdSupported,
        allowCleartextPin = allowCleartext
    )

    private fun code(decision: SecurePrintGuard.Decision): String =
        (decision as SecurePrintGuard.Decision.Refuse).code

    @Test
    fun `no secure print involved sends normally`() {
        assertTrue(decide(requested = false, pin = "", hold = "") is SecurePrintGuard.Decision.NotSecure)
    }

    @Test
    fun `a supported encrypted pin is allowed`() {
        val decision = decide()
        assertTrue(decision is SecurePrintGuard.Decision.Allow)
        assertEquals("1234", (decision as SecurePrintGuard.Decision.Allow).pin)
    }

    @Test
    fun `lost credentials refuse instead of printing openly`() {
        assertEquals("SECURE_PRINT_CREDENTIALS_LOST", code(decide(pin = "", hold = "")))
    }

    @Test
    fun `non ipp protocol refuses`() {
        assertEquals("SECURE_PRINT_REQUIRES_IPP", code(decide(protocol = "RAW")))
        assertEquals("SECURE_PRINT_REQUIRES_IPP", code(decide(protocol = "LPD")))
    }

    @Test
    fun `cleartext pin refuses unless explicitly allowed`() {
        assertEquals("SECURE_PRINT_REQUIRES_TLS", code(decide(protocol = "IPP", encrypted = false)))
        assertTrue(decide(protocol = "IPP", encrypted = false, allowCleartext = true) is SecurePrintGuard.Decision.Allow)
    }

    @Test
    fun `printer that does not support the password refuses`() {
        assertEquals("SECURE_PRINT_UNSUPPORTED_BY_PRINTER", code(decide(passwordSupported = false)))
    }

    @Test
    fun `unknown password capability is treated as unsupported`() {
        assertEquals("SECURE_PRINT_CAPABILITY_UNKNOWN", code(decide(passwordSupported = null)))
    }

    @Test
    fun `hold only entry is gated too`() {
        assertEquals("JOB_HOLD_UNSUPPORTED", code(decide(pin = "", hold = "indefinite", holdSupported = false)))
        assertEquals("JOB_HOLD_CAPABILITY_UNKNOWN", code(decide(pin = "", hold = "indefinite", holdSupported = null)))
        assertTrue(decide(pin = "", hold = "indefinite") is SecurePrintGuard.Decision.Allow)
    }

    @Test
    fun `hold only still requires ipp`() {
        assertEquals("SECURE_PRINT_REQUIRES_IPP", code(decide(pin = "", hold = "indefinite", protocol = "RAW")))
    }

    @Test
    fun `ipp only gating does not depend on the pin text`() {
        assertTrue(SecurePrintGuard.requiresIppOnly(requestedAtSubmit = true, pin = "", holdUntil = ""))
        assertTrue(SecurePrintGuard.requiresIppOnly(requestedAtSubmit = false, pin = "", holdUntil = "indefinite"))
        assertTrue(!SecurePrintGuard.requiresIppOnly(requestedAtSubmit = false, pin = "", holdUntil = ""))
    }

    @Test
    fun `a pin longer than the printer's own limit refuses`() {
        // The printer said it takes up to 4 octets; a 6-digit PIN must never reach it.
        assertEquals("SECURE_PRINT_PIN_TOO_LONG", code(decide(pin = "123456", maxPasswordLength = 4)))
    }

    @Test
    fun `a pin exactly at the printer's limit is allowed`() {
        assertTrue(decide(pin = "1234", maxPasswordLength = 4) is SecurePrintGuard.Decision.Allow)
    }

    @Test
    fun `one octet over the limit refuses`() {
        assertEquals("SECURE_PRINT_PIN_TOO_LONG", code(decide(pin = "12345", maxPasswordLength = 4)))
    }

    @Test
    fun `support with no stated limit refuses instead of assuming the protocol maximum`() {
        assertEquals("SECURE_PRINT_PIN_LENGTH_UNKNOWN", code(decide(maxPasswordLength = 0)))
    }

    @Test
    fun `a hold without a pin is not held to the pin length limit`() {
        assertTrue(
            decide(pin = "", hold = "indefinite", maxPasswordLength = 0) is SecurePrintGuard.Decision.Allow
        )
    }

    @Test
    fun `the limit is the strictest length the printer announced`() {
        val caps = SecurePrintGuard.capabilitiesFrom(
            listOf("job-password-supported" to "4", "job-password-supported" to "8"),
            holdUntil = ""
        )
        assertEquals(4, caps.maxPasswordLength)
        assertEquals(true, caps.passwordSupported)
    }
}
