package com.mtolba.printerhubpro.repo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * I-2 (spec §3): stopDiscovery must actually cancel an in-flight scan. These tests
 * pin the flag/coordination semantics of [DiscoveryScanController] (the same
 * instance PrinterRepository.scanNow/cancelDiscovery use) without any networking.
 */
class DiscoveryScanControllerTest {

    @Test
    fun `cancel with no scan in flight reports nothing to cancel`() {
        val controller = DiscoveryScanController()
        assertFalse(controller.isScanInFlight)
        assertFalse(controller.cancel())
    }

    @Test
    fun `cancel while scan is in flight reports cancelled`() {
        val controller = DiscoveryScanController()
        controller.begin()
        assertTrue(controller.isScanInFlight)
        assertFalse(controller.isCancelled)
        assertTrue(controller.cancel())
        assertTrue(controller.isCancelled)
    }

    @Test
    fun `end clears both flags`() {
        val controller = DiscoveryScanController()
        controller.begin()
        controller.cancel()
        controller.end()
        assertFalse(controller.isScanInFlight)
        assertFalse(controller.isCancelled)
        assertFalse(controller.cancel()) // nothing in flight anymore
    }

    @Test
    fun `stale cancel request never suppresses the next scan`() {
        val controller = DiscoveryScanController()
        // Cancel arrives while idle (e.g. double-tap on Stop after the scan ended).
        assertFalse(controller.cancel()) // reports "no scan in flight"
        assertTrue(controller.isCancelled)
        controller.begin() // fresh scan clears the stale request
        assertFalse(controller.isCancelled)
        controller.cancel()
        assertTrue(controller.isCancelled)
        controller.end()
    }
}
