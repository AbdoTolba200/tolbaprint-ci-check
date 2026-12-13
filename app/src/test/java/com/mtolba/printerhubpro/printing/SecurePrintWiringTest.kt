package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurePrintWiringTest {

    @Test
    fun aDeclaredHoldWithNoCredentialsIsRefusedAtTheGate() {
        // 51.87: the intent alone has to stop the send. This is the chain a refused or undecided hold
        // takes when the caller recorded the request and no PIN or token came with it - the store says
        // requested, the entry is absent, and the gate refuses rather than sending an ordinary print.
        var now = 1_000L
        val store = SecurePrintStore(ttlMs = 100, clock = { now })
        assertTrue(store.declareHold("t9"))
        val entry = store.peek("t9")
        val decision = SecurePrintGuard.decide(
            requestedAtSubmit = store.wasRequested("t9"), pin = entry?.pin.orEmpty(), holdUntil = entry?.holdUntil.orEmpty(),
            protocolName = "IPPS", transportEncrypted = true, passwordSupported = true,
            maxPasswordLength = 4, pinLengthUnit = SecurePrintGuard.PinLengthUnit.OCTETS,
            passwordRepertoireConfigured = null, holdSupported = true, requestedHoldAnnounced = false
        )
        assertEquals("SECURE_PRINT_CREDENTIALS_LOST", (decision as SecurePrintGuard.Decision.Refuse).code)
    }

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
            passwordRepertoireConfigured = null, holdSupported = true,
            requestedHoldAnnounced = false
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

    // capabilitiesAreReadFromPrinterAttributes moved to the engine: the rows are read by
    // ipp.rs's secure_print_capabilities_from, pinned by
    // holding_a_job_and_announcing_the_keyword_i_send_are_two_answers and
    // the_pin_limit_is_the_strictest_length_the_printer_announced. capabilitiesFrom is the bridge
    // call now, so on the JVM it throws; the guard half below takes a Capabilities built here.

    @Test
    fun missingOrZeroCapabilitiesAreNotSupported() {
        // "Nobody could ask" and "the printer said no" are different facts and both must refuse.
        val none = SecurePrintGuard.Capabilities(passwordSupported = null, holdSupported = null)
        val zero = SecurePrintGuard.Capabilities(passwordSupported = false, holdSupported = false)
        assertNull(none.passwordSupported); assertNull(none.holdSupported)
        assertEquals(false, zero.passwordSupported)
        assertEquals(false, zero.holdSupported)
        // and the guard turns both into a refusal
        // Named, not positional: a positional call is what let a new parameter turn a Boolean into an
        // Int at the call site and still look plausible.
        val d = SecurePrintGuard.decide(
            requestedAtSubmit = true, pin = "1234", holdUntil = "", protocolName = "IPPS",
            transportEncrypted = true, passwordSupported = none.passwordSupported,
            maxPasswordLength = 4, pinLengthUnit = SecurePrintGuard.PinLengthUnit.OCTETS,
            passwordRepertoireConfigured = null, holdSupported = none.holdSupported,
            requestedHoldAnnounced = false
        )
        assertEquals("SECURE_PRINT_CAPABILITY_UNKNOWN", (d as SecurePrintGuard.Decision.Refuse).code)
    }
}
