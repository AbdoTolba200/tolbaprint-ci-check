package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 38.4: a busy printer with nothing to offer says why.
 *
 * The service already offered a free alternative when it had one. When it had none, it said nothing, which
 * reads as "the app did not notice the printer is busy". The row wants the reason in words, so the screen can
 * show it and the decision record keeps it.
 */
class Row38_4BusyReasonTest {

    private fun printer(
        id: String,
        sizes: List<String>? = listOf("iso_a4_210x297mm"),
        queued: Int? = 0,
        state: String = "IDLE"
    ) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = state,
        trays = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaSize = "iso_a4_210x297mm", levelPercent = 60)),
        supportedMediaSizes = sizes,
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = queued,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    @Test
    fun `a busy printer with no free printer names itself and says why nothing is offered`() {
        val r = PrintPlanService.build(
            needs = JobNeeds(pages = 3),
            documentClass = "report",
            printers = listOf(printer("a", queued = 5, state = "PROCESSING")),
            userChosenPrinterId = "a"
        )
        assertNull("nothing free to offer", r.busyAlternative)
        val reason = assertNotNull(r.busyNoAlternativeReasonAr).let { r.busyNoAlternativeReasonAr!! }
        assertTrue("the reason names the printer the user is on: $reason", reason.contains("Printer a"))
        assertTrue("the reason says nothing compatible is free: $reason", reason.contains("متوافقة"))
        assertTrue("the reason says the job stays where it is: $reason", reason.contains("سيبقى الطلب عليها"))
    }

    @Test
    fun `a busy printer whose only alternative cannot take the job says why`() {
        val r = PrintPlanService.build(
            needs = JobNeeds(pages = 3, mediaSize = "A4"),
            documentClass = "report",
            printers = listOf(
                printer("a", queued = 5, state = "PROCESSING"),
                printer("b", sizes = listOf("iso_a3_297x420mm"))
            ),
            userChosenPrinterId = "a"
        )
        assertNull(r.busyAlternative)
        assertNotNull("a busy printer with an incompatible neighbour still owes a reason", r.busyNoAlternativeReasonAr)
    }

    @Test
    fun `an idle printer has no busy reason to give`() {
        val r = PrintPlanService.build(JobNeeds(pages = 3), "report", listOf(printer("a"), printer("b")))
        assertNull(r.busyAlternative)
        assertNull("nothing is busy, so there is nothing to explain", r.busyNoAlternativeReasonAr)
    }

    @Test
    fun `a busy printer with a free alternative gives the alternative, not a reason`() {
        val r = PrintPlanService.build(
            needs = JobNeeds(pages = 3),
            documentClass = "report",
            printers = listOf(printer("a", queued = 5, state = "PROCESSING"), printer("b")),
            userChosenPrinterId = "a"
        )
        assertNotNull(r.busyAlternative)
        assertNull("an offer needs no excuse", r.busyNoAlternativeReasonAr)
    }
}
