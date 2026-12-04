package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 51.17, whole sentence: when a strong piece of evidence (a printer-vendor MAC, an IPP answer)
 * meets a response that points at another device, the confidence drops and BOTH sides are shown,
 * instead of one winning silently. And a word that only contains a marker ("Nashville", "switchboard")
 * must not manufacture that conflict. Written, not compiled, not run. Showing the lines to the user
 * is a UI step that does not exist yet; this tests the lines the engine produces.
 */
class Row51_17ContradictionTests {

    private fun signals(title: String, ipp: Boolean = true, macVendor: String = "HP Inc.") =
        DiscoveryFingerprint.signalsFromProbe(
            ip = "192.168.1.40", observedAtMs = 1_700_000_000_000L,
            openPorts = if (ipp) listOf(631) else emptyList(),
            httpAnswered = title.isNotBlank(), web80 = title.isNotBlank(), web443 = false, snmpAnswered = false,
            protocol = if (ipp) "IPP" else "", protocolConfidence = if (ipp) 80 else 0, protocolBanner = "",
            httpTitle = title, httpServer = "", httpBody = "",
            snmpSysDescr = "", snmpModel = "", snmpPrinterName = "",
            macAddress = if (macVendor.isBlank()) "" else "3C:D9:2B:00:00:01", macVendor = macVendor,
            mdnsServiceType = "", mdnsTxtRecords = emptyList(), reverseDnsName = ""
        )

    @Test
    fun printerVendorMacAgainstACameraResponseDropsConfidenceAndNamesBothSides() {
        val conflict = DiscoveryFingerprint.evaluate(signals("Network Camera - Live View"))
        val clean = DiscoveryFingerprint.evaluate(signals("Office Printer"))
        assertTrue(conflict.contradictions.isNotEmpty())
        val line = conflict.contradictions.first()
        assertTrue("non-printer side named: $line", line.contains("camera"))
        assertTrue("printer side named: $line", line.contains("IPP attributes answered"))
        assertTrue(conflict.confidence < clean.confidence)
    }

    @Test
    fun wordsThatOnlyContainAMarkerDoNotMakeAConflict() {
        val clean = DiscoveryFingerprint.evaluate(signals("Office Printer"))
        for (title in listOf("Nashville Public Library Printer", "Switchboard Office Printer", "Gatewayside Printer")) {
            val v = DiscoveryFingerprint.evaluate(signals(title))
            assertTrue("$title must give no contradiction, got ${v.contradictions}", v.contradictions.isEmpty())
            assertEquals(title, clean.confidence, v.confidence)
        }
    }

    @Test
    fun wholeWordMarkersStillConflict() {
        for ((title, token) in listOf("Synology NAS DS920+" to "nas", "nas-server" to "nas", "NAS" to "nas")) {
            val v = DiscoveryFingerprint.evaluate(signals(title))
            assertTrue("$title must conflict", v.contradictions.any { it.contains("\"$token\"") })
        }
    }

    @Test
    fun theConflictIsNotHiddenWhenNothingOnThePrinterSideAnswered() {
        val v = DiscoveryFingerprint.evaluate(signals("Network Camera - Live View", ipp = false))
        assertTrue(v.contradictions.first().contains("nothing on the printer side answered"))
        assertFalse(v.isConfirmedPrinter)
    }
}
