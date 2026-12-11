package com.mtolba.printerhubpro.tile

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Row 51.61: refuse on knowledge, defer on ignorance.
 *
 * What this proves: every reason the tile can report lands on the right side of that line, and the door never
 * refuses on a question it could not ask. The mutation that must turn it red: moving STATE_UNREADABLE (or any
 * STATE_* that means "not known") into the REFUSE set, which is the door refusing when the phone was busy.
 *
 * Written, not run: no Kotlin compiler where this was written. CI is the first execution.
 */
class QuickPrintDoorTest {

    // The tile reads PrinterDevice.onlineState(), which parses the `status` field - not lastStatusDetails,
    // which is the free-text detail beside it. A fixture that set the wrong field would still compile and
    // would assert the wrong thing.
    private fun printer(status: String, isDefault: Boolean = true): PrinterDevice =
        PrinterDevice(
            id = "p1",
            name = "Office",
            ip = "192.168.1.20",
            isDefault = isDefault,
            status = status,
        )

    @Test
    fun `nothing saved and no default chosen are both known refusals`() {
        assertEquals(QuickPrintDoorAnswer.REFUSE, QuickPrintDoor.decide(emptyList()).answer)
        assertEquals(
            QuickPrintTileReason.NO_PRINTERS,
            QuickPrintDoor.decide(emptyList()).reason
        )
        val notDefault = listOf(printer("online", isDefault = false))
        assertEquals(QuickPrintDoorAnswer.REFUSE, QuickPrintDoor.decide(notDefault).answer)
        assertEquals(QuickPrintTileReason.NO_DEFAULT_PRINTER, QuickPrintDoor.decide(notDefault).reason)
    }

    @Test
    fun `a printer that reported itself offline is a known refusal, and it is named`() {
        val decision = QuickPrintDoor.decide(listOf(printer("offline")))
        assertEquals(QuickPrintDoorAnswer.REFUSE, decision.answer)
        assertEquals(QuickPrintTileReason.OFFLINE, decision.reason)
        // The name is the widget's own name for it, so the two surfaces speak the same word.
        assertEquals("Office", decision.printerName)
    }

    @Test
    fun `every state the app could not read defers instead of refusing`() {
        // The line the whole row turns on: a door that refuses on "I could not check" is a door that refuses
        // when the phone was busy, and that is how a feature gets turned off by the person using it.
        for (state in listOf("", "unsupported", "unknown")) {
            val decision = QuickPrintDoor.decide(listOf(printer(state)))
            assertEquals("state \"$state\" must defer, not refuse", QuickPrintDoorAnswer.DEFER, decision.answer)
        }
        assertEquals(QuickPrintDoorAnswer.DEFER, QuickPrintDoor.unreadable().answer)
        assertEquals(QuickPrintTileReason.STATE_UNREADABLE, QuickPrintDoor.unreadable().reason)
    }

    @Test
    fun `a printer that can take the job proceeds, and the decision still carries the reason for the log`() {
        for (state in listOf("online", "busy", "degraded")) {
            val decision = QuickPrintDoor.decide(listOf(printer(state)))
            assertEquals("state \"$state\" must proceed", QuickPrintDoorAnswer.PROCEED, decision.answer)
            // Never empty: a log line that says "proceeded" with no reason is a line nobody can read later.
            assertEquals(true, decision.reason.name.isNotEmpty())
        }
    }

    @Test
    fun `the decision is the tile's, not a second reading of the printer`() {
        // The mutation that must turn this red: any rule in the door that is not the tile's own answer. The door
        // asks the tile and maps its reason, so the two surfaces cannot disagree about the same printer.
        val printers = listOf(printer("offline"))
        val tile = QuickPrintTile.snapshotFor(printers)
        assertEquals(QuickPrintDoor.decide(printers), QuickPrintDoor.decide(tile))
    }
}
