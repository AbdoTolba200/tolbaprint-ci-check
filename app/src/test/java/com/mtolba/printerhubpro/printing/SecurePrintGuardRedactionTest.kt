package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6x3: the PIN must never appear in a rendered decision. */
class SecurePrintGuardRedactionTest {

    @Test
    fun `allow does not print the pin`() {
        val allow = SecurePrintGuard.Decision.Allow("987654", "indefinite")
        val text = allow.toString()
        assertFalse(text.contains("987654"))
        assertTrue(text.contains("redacted"))
    }

    @Test
    fun `allow does not print the hold token value`() {
        val text = SecurePrintGuard.Decision.Allow("", "hold-token-abc").toString()
        assertFalse(text.contains("hold-token-abc"))
    }

    @Test
    fun `refuse still shows its code, which is what a log needs`() {
        val refuse = SecurePrintGuard.Decision.Refuse("SECURE_PRINT_REQUIRES_TLS", "سبب")
        assertTrue(refuse.toString().contains("SECURE_PRINT_REQUIRES_TLS"))
    }
}
