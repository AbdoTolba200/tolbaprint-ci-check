package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 38.4: what the screen receives about a busy printer.
 *
 * Either an alternative to offer, or the reason there is none. A busy printer must never arrive as two nulls
 * that read as "not busy", and an idle printer must never arrive with an excuse attached.
 */
class Row38_4BusyNoticePayloadTest {

    private fun printer(id: String, queued: Int? = 0, state: String = "IDLE") = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = state,
        trays = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaSize = "iso_a4_210x297mm", levelPercent = 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = queued,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    @Test
    fun `a busy printer with a free neighbour arrives as an alternative, with no excuse beside it`() {
        val result = PrintPlanService.build(
            needs = JobNeeds(pages = 3),
            documentClass = "report",
            printers = listOf(printer("a", queued = 5, state = "PROCESSING"), printer("b")),
            userChosenPrinterId = "a"
        )
        val payload = BusyNoticePayload.of(result)
        assertEquals(true, payload["ok"])
        val alt = payload["alternative"] as Map<*, *>?
        assertNotNull(alt)
        assertEquals("b", alt!!["printerId"])
        assertEquals("Printer b", alt["displayName"])
        assertTrue((alt["textAr"] as String).contains("Printer b"))
        assertEquals(false, alt["switchAutomatically"])
        assertNull("an offer carries no excuse", payload["reasonAr"])
    }

    @Test
    fun `a busy printer with nothing to offer arrives as the reason, not as silence`() {
        val result = PrintPlanService.build(
            needs = JobNeeds(pages = 3),
            documentClass = "report",
            printers = listOf(printer("a", queued = 5, state = "PROCESSING")),
            userChosenPrinterId = "a"
        )
        val payload = BusyNoticePayload.of(result)
        assertNull(payload["alternative"])
        val reason = payload["reasonAr"] as String?
        assertNotNull(reason)
        assertTrue(reason!!.contains("Printer a"))
    }

    @Test
    fun `an idle printer arrives with neither, so the screen shows nothing`() {
        val result = PrintPlanService.build(
            needs = JobNeeds(pages = 3),
            documentClass = "report",
            printers = listOf(printer("a"), printer("b"))
        )
        val payload = BusyNoticePayload.of(result)
        assertEquals(true, payload["ok"])
        assertNull(payload["alternative"])
        assertNull(payload["reasonAr"])
    }
}
