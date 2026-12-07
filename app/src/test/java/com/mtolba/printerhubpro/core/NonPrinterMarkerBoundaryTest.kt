package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Spec §51.17 / §51.28, word boundaries.
 *
 * The non-printer markers are short words: "nas", "switch", "dvr", "router", "camera". A
 * plain substring test turned ordinary page titles into false contradictions, and a
 * contradiction is exactly what pushes a device down to "not a printer". These cases pin
 * the rule in both directions: a word that merely contains a marker is not a
 * contradiction, and a marker that really names the device still is one.
 */
class NonPrinterMarkerBoundaryTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private val at = 1_764_000_000_000L

    private fun verdictFor(title: String, ippAnswered: Boolean = false): FingerprintVerdict =
        DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.30",
                observedAtMs = at,
                openPorts = if (ippAnswered) listOf(631, 9100) else listOf(80),
                respondingPorts = if (ippAnswered) listOf(631) else listOf(80),
                ippAttributesAnswered = ippAnswered,
                httpTitle = title
            )
        )

    /** The bug this fixes: "Nashville" contains "nas", and the printer was then denied. */
    @Test
    fun aTitleThatMerelyContainsNasIsNotAContradiction() {
        val verdict = verdictFor("Nashville Public Library - Printing", ippAnswered = true)
        assertTrue(
            "a city name must not contradict a real IPP answer: ${verdict.contradictions}",
            verdict.contradictions.isEmpty()
        )
        assertFalse(verdict.looksLikeNonPrinter)
        assertEquals(DeviceBand.PRINTER_CANDIDATE, verdict.band)
    }

    /** "switchboard" contains "switch" and is not a network switch. */
    @Test
    fun aWordThatMerelyContainsSwitchIsNotAContradiction() {
        val verdict = verdictFor("Switchboard control panel")
        assertTrue(verdict.contradictions.isEmpty())
        assertFalse(verdict.looksLikeNonPrinter)
    }

    /** A marker followed by more letters is a different word, not the marker. */
    @Test
    fun aMarkerGluedToAnotherWordIsNotAMatch() {
        val verdict = verdictFor("gatewayside portal")
        assertTrue(verdict.contradictions.isEmpty())
    }

    /** A device that really is a NAS is still named, so the fix does not blind the rule. */
    @Test
    fun aRealNasIsStillNamedAsANonPrinter() {
        val verdict = verdictFor("Synology NAS DS920+")
        assertTrue(
            "the NAS must still be named: ${verdict.contradictions}",
            verdict.contradictions.isNotEmpty()
        )
        assertTrue(verdict.looksLikeNonPrinter)
        assertFalse(verdict.mayBeOfferedForPrinting)
        assertEquals(DeviceAction.IGNORE, verdict.primaryAction)
        assertEquals(DeviceBand.UNKNOWN_DEVICE, verdict.band)
    }

    /** Standalone, hyphenated and punctuated forms are all the marker. */
    @Test
    fun aMarkerAtAWordBoundaryStillMatches() {
        val titles = listOf("NAS", "nas-server", "Home NAS (2-bay)", "File-Server")
        titles.forEach { title ->
            val verdict = verdictFor(title)
            assertTrue("$title must be named as a non-printer", verdict.contradictions.isNotEmpty())
        }
    }
}
