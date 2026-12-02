package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 29.5 and 30.5 at the production seam: the stored device is mapped into the engine's input, and
 * the capability trust travels with it instead of being computed only in tests.
 */
class PrintDecisionInputsTrustTest {

    private val now = 1_767_000_000_000L

    @Test
    fun `a device with a fresh successful query arrives live confirmed`() {
        val snapshot = PrintDecisionInputs.snapshot(
            PrinterDevice(
                id = "p1",
                name = "Office",
                ip = "10.0.0.1",
                capabilityTruth = CapabilityAvailability.AVAILABLE.name,
                lastCapabilitiesSync = now - 5_000L,
                ippSupported = true,
                supportedColorModes = "COLOR,MONOCHROME"
            ),
            nowMs = now
        )
        val trust = snapshot.capabilityTrust
        assertEquals(CapabilitySource.LIVE_PROTOCOL, trust?.source)
        assertTrue(trust?.liveConfirmed == true)
        assertEquals("IPP", trust?.protocol)
        assertEquals(AttributeConfidence.CONFIRMED, trust?.confidence)
    }

    @Test
    fun `a device that told us nothing arrives claiming nothing`() {
        val snapshot = PrintDecisionInputs.snapshot(PrinterDevice(id = "p2", name = "Unknown", ip = "10.0.0.2"), nowMs = now)
        val trust = snapshot.capabilityTrust
        assertEquals(CapabilitySource.NONE, trust?.source)
        assertFalse(trust?.liveConfirmed == true)
        assertEquals(AttributeConfidence.INFERRED, trust?.confidence)
    }

    @Test
    fun `a stale query arrives live but not confirmed`() {
        val snapshot = PrintDecisionInputs.snapshot(
            PrinterDevice(
                id = "p3",
                name = "Old",
                ip = "10.0.0.3",
                capabilityTruth = CapabilityAvailability.AVAILABLE.name,
                lastCapabilitiesSync = now - 3L * 24 * 60 * 60 * 1000,
                snmpSupported = true
            ),
            nowMs = now
        )
        assertEquals(CapabilitySource.LIVE_PROTOCOL, snapshot.capabilityTrust?.source)
        assertEquals(CapabilityFreshness.STALE, snapshot.capabilityTrust?.freshness)
        assertFalse(snapshot.capabilityTrust?.liveConfirmed == true)
    }

    @Test
    fun `the mapper still invents neither a queue nor a wait`() {
        val snapshot = PrintDecisionInputs.snapshot(
            PrinterDevice(id = "p4", name = "Idle", ip = "10.0.0.4", status = "IDLE"),
            nowMs = now
        )
        assertNull(snapshot.queuedJobs)
        assertNull(snapshot.expectedRemainingMs)
    }
}
