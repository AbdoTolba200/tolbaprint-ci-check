package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurePrintWiringTest {

    @Test
    fun requestedFlagSurvivesTheTtlPurge() {
        var now = 1_000L
        val store = SecurePrintStore(ttlMs = 100, clock = { now })
        assertTrue(store.put("t1", "4821", "indefinite"))
        assertTrue(store.wasRequested("t1"))
        now += 500
        assertNull(store.peek("t1"))
        assertTrue("an expired entry must still count as requested", store.wasRequested("t1"))
        // ...so the guard refuses instead of printing openly.
        val decision = SecurePrintGuard.decide(
            requestedAtSubmit = store.wasRequested("t1"), pin = "", holdUntil = "",
            protocolName = "IPPS", transportEncrypted = true, passwordSupported = true,
            maxPasswordLength = 4, pinLengthUnit = SecurePrintGuard.PinLengthUnit.OCTETS,
            passwordRepertoireConfigured = null, holdSupported = true
        )
        assertEquals("SECURE_PRINT_CREDENTIALS_LOST", (decision as SecurePrintGuard.Decision.Refuse).code)
    }

    @Test
    fun explicitClearForgetsTheRequest() {
        val store = SecurePrintStore()
        store.put("t1", "4821")
        store.clear("t1")
        assertFalse(store.wasRequested("t1"))
        store.put("t2", "4821"); store.put("t3", "", "indefinite")
        store.clearAll()
        assertFalse(store.wasRequested("t2") || store.wasRequested("t3"))
    }

    @Test
    fun invalidPutDoesNotMarkRequested() {
        val store = SecurePrintStore()
        assertFalse(store.put("t1", "12\n34"))
        assertFalse(store.wasRequested("t1"))
    }

    @Test
    fun capabilitiesAreReadFromPrinterAttributes() {
        val attrs = listOf(
            "printer-name" to "X",
            "job-password-supported" to "4",
            "job-hold-until-supported" to "no-hold",
            "job-hold-until-supported" to "indefinite"
        )
        val caps = SecurePrintGuard.capabilitiesFrom(attrs, "indefinite")
        assertEquals(true, caps.passwordSupported)
        assertEquals(true, caps.holdSupported)
    }

    @Test
    fun missingOrZeroCapabilitiesAreNotSupported() {
        val none = SecurePrintGuard.capabilitiesFrom(listOf("printer-name" to "X"), "indefinite")
        assertNull(none.passwordSupported); assertNull(none.holdSupported)
        val zero = SecurePrintGuard.capabilitiesFrom(
            listOf("job-password-supported" to "0", "job-hold-until-supported" to "no-hold"), "indefinite"
        )
        assertEquals(false, zero.passwordSupported)
        assertEquals(false, zero.holdSupported)
        // and the guard turns both into a refusal
        // Named, not positional: a positional call is what let a new parameter turn a Boolean into an
        // Int at the call site and still look plausible.
        val d = SecurePrintGuard.decide(
            requestedAtSubmit = true, pin = "1234", holdUntil = "", protocolName = "IPPS",
            transportEncrypted = true, passwordSupported = none.passwordSupported,
            maxPasswordLength = 4, pinLengthUnit = SecurePrintGuard.PinLengthUnit.OCTETS,
            passwordRepertoireConfigured = null, holdSupported = none.holdSupported
        )
        assertEquals("SECURE_PRINT_CAPABILITY_UNKNOWN", (d as SecurePrintGuard.Decision.Refuse).code)
    }
}
