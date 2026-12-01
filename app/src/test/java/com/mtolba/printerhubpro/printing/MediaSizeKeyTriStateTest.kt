package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 7a3: unknown is not a mismatch at the printer level. */
class MediaSizeKeyTriStateTest {

    private fun printer(sizes: List<String>?, trays: List<ReportedTray>) = PrinterSnapshot(
        printerId = "p1",
        displayName = "Printer 1",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = trays,
        supportedMediaSizes = sizes,
        stateSource = "snmp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    @Test
    fun `compatible is tri-state`() {
        assertEquals(true, MediaSizeKey.compatible("A4", "iso_a4_210x297mm"))
        assertEquals(false, MediaSizeKey.compatible("A4", "iso_a3_297x420mm"))
        assertNull(MediaSizeKey.compatible("A4", "درج علوي"))
        assertNull(MediaSizeKey.compatible(null, "A4"))
    }

    @Test
    fun `arabic labelled tray with no advertised sizes does not block`() {
        val trays = listOf(ReportedTray("t1", "الدرج العلوي", "درج علوي", null, 50))
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, mediaSize = "A4"),
            listOf(printer(sizes = null, trays = trays))
        )
        val blocked = d.rejected.flatMap { it.blockers }.map { it.code }
        assertTrue("must not be NO_TRAY_WITH_SIZE: $blocked", "NO_TRAY_WITH_SIZE" !in blocked)
        assertTrue("must not be SIZE_UNSUPPORTED: $blocked", "SIZE_UNSUPPORTED" !in blocked)
    }

    @Test
    fun `a readable list that really lacks the size still blocks`() {
        val trays = listOf(ReportedTray("t1", "Tray 1", "na_letter_8.5x11in", "stationery", 50))
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, mediaSize = "A4"),
            listOf(printer(sizes = listOf("na_letter_8.5x11in"), trays = trays))
        )
        val blocked = d.rejected.flatMap { it.blockers }.map { it.code }
        assertTrue("expected SIZE_UNSUPPORTED in $blocked", "SIZE_UNSUPPORTED" in blocked)
    }

    @Test
    fun `a mixed list with one readable mismatch does not block`() {
        // The exact case from review 3: an Arabic tray name next to na_letter, asking for A4. The
        // Arabic entry may be the A4 tray, so one readable "no" is not proof of anything.
        val trays = listOf(
            ReportedTray("t1", "الدرج العلوي", "درج علوي", null, 50),
            ReportedTray("t2", "Tray 2", "na_letter_8.5x11in", "stationery", 50)
        )
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, mediaSize = "A4"),
            listOf(printer(sizes = listOf("درج علوي", "na_letter_8.5x11in"), trays = trays))
        )
        val blocked = d.rejected.flatMap { it.blockers }.map { it.code }
        assertTrue("must not block on a mixed list: $blocked", "SIZE_UNSUPPORTED" !in blocked)
    }

    @Test
    fun `a fully readable list with no match still blocks`() {
        val trays = listOf(
            ReportedTray("t1", "Tray 1", "na_letter_8.5x11in", "stationery", 50),
            ReportedTray("t2", "Tray 2", "na_legal_8.5x14in", "stationery", 50)
        )
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, mediaSize = "A4"),
            listOf(printer(sizes = listOf("na_letter_8.5x11in", "na_legal_8.5x14in"), trays = trays))
        )
        val blocked = d.rejected.flatMap { it.blockers }.map { it.code }
        assertTrue("expected SIZE_UNSUPPORTED in $blocked", "SIZE_UNSUPPORTED" in blocked)
    }

    @Test
    fun `a mix of readable and unreadable entries blocks only on the readable ones`() {
        val trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 50))
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, mediaSize = "A4"),
            listOf(printer(sizes = listOf("درج", "iso_a4_210x297mm"), trays = trays))
        )
        assertEquals("p1", d.chosenPrinterId)
    }
}
