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
        pinLengthUnit: SecurePrintGuard.PinLengthUnit = SecurePrintGuard.PinLengthUnit.OCTETS,
        repertoire: String? = null,
        holdSupported: Boolean? = true,
        holdAnnounced: Boolean = true,
        allowCleartext: Boolean = false
    ) = SecurePrintGuard.decide(
        requestedAtSubmit = requested,
        pin = pin,
        holdUntil = hold,
        protocolName = protocol,
        transportEncrypted = encrypted,
        passwordSupported = passwordSupported,
        maxPasswordLength = maxPasswordLength,
        pinLengthUnit = pinLengthUnit,
        passwordRepertoireConfigured = repertoire,
        holdSupported = holdSupported,
        requestedHoldAnnounced = holdAnnounced,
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
    fun `a hold keyword the printer did not announce is refused`() {
        // 51.87: the printer holds night jobs, not this one. Sending it would print on a timer while the
        // app says the job waits for release, so the keyword itself has to be in the printer's own list.
        assertEquals(
            "JOB_HOLD_KEYWORD_NOT_ANNOUNCED",
            code(decide(pin = "", hold = "indefinite", holdSupported = true, holdAnnounced = false))
        )
        assertTrue(
            decide(pin = "", hold = "indefinite", holdSupported = true, holdAnnounced = true)
                is SecurePrintGuard.Decision.Allow
        )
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
    fun `four Arabic-Indic digits are four characters and eight octets`() {
        val pin = "\u0661\u0662\u0663\u0664"
        // A printer whose range is 4 to 4 characters accepts it; the same PIN is eight octets.
        assertTrue(
            decide(pin = pin, maxPasswordLength = 4, pinLengthUnit = SecurePrintGuard.PinLengthUnit.CHARACTERS, repertoire = "arabic-digits")
                is SecurePrintGuard.Decision.Allow
        )
        assertEquals(
            "SECURE_PRINT_PIN_TOO_LONG",
            code(decide(pin = pin, maxPasswordLength = 4, pinLengthUnit = SecurePrintGuard.PinLengthUnit.OCTETS, repertoire = "arabic-digits"))
        )
    }

    @Test
    fun `neither attribute means the printer does not offer a PIN`() {
        // The rule that reads the rows is the engine's (ipp.rs
        // neither_attribute_means_the_printer_never_offered_a_pin). This keeps the guard's half:
        // an unknown capability is a refusal with its own code, not a silent open print.
        val caps = SecurePrintGuard.Capabilities(passwordSupported = null, holdSupported = null)
        assertEquals(null, caps.passwordSupported)
        assertEquals("SECURE_PRINT_CAPABILITY_UNKNOWN", code(decide(passwordSupported = caps.passwordSupported, maxPasswordLength = caps.maxPasswordLength)))
    }

    @Test
    fun `a zero octet limit is support that is administratively disabled`() {
        // Engine rule: a_zero_octet_limit_is_support_that_is_administratively_disabled.
        val caps = SecurePrintGuard.Capabilities(passwordSupported = false, holdSupported = null, maxPasswordLength = 0)
        assertEquals(false, caps.passwordSupported)
        assertEquals(0, caps.maxPasswordLength)
    }

    @Test
    fun `a capability read without the engine throws instead of answering`() {
        // Catches a bridge that answers "no PIN, no hold" when the native library is missing: that is
        // the printer being reported as supporting nothing, when the truth is nobody could ask it.
        //
        // The engine's absence is set here rather than assumed: `runtimeLoadedOverrideForTest` is the
        // process-wide switch three other tests already use, and whether the library happens to load
        // in a unit-test JVM is not something this test can depend on - it failed in CI precisely
        // because the engine did load, so the call answered and nothing threw.
        com.mtolba.printerhubpro.nativecore.RustNetBridge.runtimeLoadedOverrideForTest = false
        try {
            SecurePrintGuard.capabilitiesFrom(listOf("job-password-supported" to "4"), holdUntil = "")
            org.junit.Assert.fail("expected DiscoveryChannelUnavailable")
        } catch (expected: com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable) {
            // refused to answer, which is the point
        } finally {
            com.mtolba.printerhubpro.nativecore.RustNetBridge.runtimeLoadedOverrideForTest = null
        }
    }
    @Test
    fun `a non ascii pin is refused when the printer never said which characters it takes`() {
        // PWG 5100.11 makes a repertoire attribute mandatory beside the character range. A printer
        // that omits it still supports job-password, so the feature is not refused - but a PIN we
        // cannot prove it accepts is, because the device would reject the job. The row reading that
        // produced these values is pinned in the engine by a_character_range_wins_over_the_octet_attribute.
        val caps = SecurePrintGuard.Capabilities(
            passwordSupported = true,
            holdSupported = null,
            maxPasswordLength = 4,
            pinLengthUnit = SecurePrintGuard.PinLengthUnit.CHARACTERS,
            passwordRepertoireConfigured = null
        )
        assertEquals(
            "SECURE_PRINT_PIN_REPERTOIRE_UNKNOWN",
            code(decide(pin = "\u0661\u0662\u0663\u0664", maxPasswordLength = caps.maxPasswordLength, pinLengthUnit = caps.pinLengthUnit, repertoire = caps.passwordRepertoireConfigured))
        )
    }

    @Test
    fun `the same pin is allowed when the printer names a repertoire that takes it`() {
        val caps = SecurePrintGuard.Capabilities(
            passwordSupported = true,
            holdSupported = null,
            maxPasswordLength = 4,
            pinLengthUnit = SecurePrintGuard.PinLengthUnit.CHARACTERS,
            passwordRepertoireConfigured = "arabic-digits"
        )
        assertTrue(
            decide(pin = "\u0661\u0662\u0663\u0664", maxPasswordLength = caps.maxPasswordLength, pinLengthUnit = caps.pinLengthUnit, repertoire = caps.passwordRepertoireConfigured)
                is SecurePrintGuard.Decision.Allow
        )
    }
}
