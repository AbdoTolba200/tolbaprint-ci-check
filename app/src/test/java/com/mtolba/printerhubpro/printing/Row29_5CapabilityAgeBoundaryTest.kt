package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 29.5: source and freshness are independent, liveConfirmed is true only for a fresh successful
 * query, and an answer older than 24 hours is STALE.
 *
 * CapabilityTrustTest proved a 3 day old read and a 5 second old read, and that a caller-supplied
 * window is honoured. The 24 hour default itself was not pinned: moving it to a week would still pass
 * the 3 day case's neighbours. These tests use the spec's 24 hours in plain hours, not the constant.
 */
class Row29_5CapabilityAgeBoundaryTest {

    private val now = 1_767_000_000_000L
    private val hour = 60L * 60L * 1000L

    private fun device(syncedAgoMs: Long) = PrinterDevice(
        name = "Office Printer",
        ip = "10.0.0.10",
        capabilityTruth = CapabilityAvailability.AVAILABLE.name,
        lastCapabilitiesSync = now - syncedAgoMs,
        ippSupported = true
    )

    /**
     * Fails at CapabilityTrust.kt:70-74 (the freshness `when`) if a 1 hour old success stops being
     * FRESH, and at the liveConfirmed expression (:87-89) if a fresh success stops being confirmed.
     */
    @Test
    fun `a successful query one hour old is fresh and confirmed`() {
        val trust = CapabilityTrustRules.resolve(device(1 * hour), now)
        assertEquals(CapabilitySource.LIVE_PROTOCOL, trust.source)
        assertEquals(CapabilityFreshness.FRESH, trust.freshness)
        assertTrue(trust.liveConfirmed)
        assertEquals(AttributeConfidence.CONFIRMED, trust.confidence)
        assertEquals(1 * hour, trust.ageMs)
    }

    /**
     * Fails at DEFAULT_STALE_AFTER_MS (CapabilityTrust.kt:44) if the window grows past 25 hours, and at
     * the liveConfirmed expression if a stale read could still be confirmed. The source stays
     * LIVE_PROTOCOL: old does not change where the answer came from.
     */
    @Test
    fun `a successful query 25 hours old is stale and not confirmed but still a live read`() {
        val trust = CapabilityTrustRules.resolve(device(25 * hour), now)
        assertEquals(CapabilityFreshness.STALE, trust.freshness)
        assertFalse(trust.liveConfirmed)
        assertEquals(CapabilitySource.LIVE_PROTOCOL, trust.source)
        assertEquals(AttributeConfidence.REPORTED, trust.confidence)
    }

    /**
     * Fails at DEFAULT_STALE_AFTER_MS if it shrinks below 24 hours (23h59m turns STALE) or grows
     * (24h plus one millisecond stays FRESH). "Older than 24 hours" is the spec's wording, so exactly
     * 24 hours is still fresh.
     */
    @Test
    fun `the default window is 24 hours`() {
        assertEquals(CapabilityFreshness.FRESH, CapabilityTrustRules.resolve(device(24 * hour - 60_000L), now).freshness)
        assertEquals(CapabilityFreshness.FRESH, CapabilityTrustRules.resolve(device(24 * hour), now).freshness)
        assertEquals(CapabilityFreshness.STALE, CapabilityTrustRules.resolve(device(24 * hour + 1L), now).freshness)
    }
}
