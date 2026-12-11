package com.mtolba.printerhubpro.tile

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Row 50.53, the fact the app was told and never used: a printer that reports a jam, an empty tray or an error
 * cannot take a job, and every door surface said "the app could not check" because the tile read only the online
 * state.
 *
 * The precedence is the half a reader will assume backwards, so it is asserted directly: an offline printer is
 * asked nothing, so a condition stored from an earlier probe is stale news and the answer is OFFLINE. Only a
 * printer we could reach has a condition worth believing over its online state.
 *
 * What must turn this red: dropping the condition step (a jam reads STATE_UNKNOWN again), or moving it above the
 * offline check (an offline and jammed printer then reads NEEDS_ATTENTION, which is a claim about a printer we
 * could not ask).
 *
 * Written, not run: no Kotlin compiler where this was written. CI is the first execution.
 */
class QuickPrintConditionTest {

    private fun printer(
        status: String = "online",
        paperStatus: String = "",
        healthSummary: String = "",
        isDefault: Boolean = true,
    ): PrinterDevice = PrinterDevice(
        id = "p1",
        name = "Office",
        ip = "192.168.1.20",
        isDefault = isDefault,
        status = status,
        paperStatus = paperStatus,
        // errorState() merges lastStatusDetails and healthSummary; the fixture sets the one the parse reads.
        healthSummary = healthSummary,
    )

    @Test
    fun `a jammed printer is attention, not an unknown state`() {
        val snapshot = QuickPrintTile.snapshotFor(listOf(printer(paperStatus = "jammed")))
        assertEquals(QuickPrintTileReason.NEEDS_ATTENTION, snapshot.reason)
        assertEquals(CONDITION_JAMMED, snapshot.condition)
        assertEquals(QuickPrintTileStatus.INACTIVE, snapshot.status)
        assertEquals("Office", snapshot.printerName)
    }

    @Test
    fun `an empty tray and a reported error are their own conditions`() {
        assertEquals(
            CONDITION_PAPER_EMPTY,
            QuickPrintTile.snapshotFor(listOf(printer(paperStatus = "empty"))).condition
        )
        assertEquals(
            CONDITION_ERROR,
            QuickPrintTile.snapshotFor(listOf(printer(healthSummary = "error"))).condition
        )
    }

    @Test
    fun `an offline printer reads as offline even when a condition is stored beside it`() {
        // The mutation this pins: moving the condition step above the offline check. The jam is from an earlier
        // probe; the printer is not answering now, so the honest answer is that we could not ask.
        val snapshot = QuickPrintTile.snapshotFor(
            listOf(printer(status = "offline", paperStatus = "jammed"))
        )
        assertEquals(QuickPrintTileReason.OFFLINE, snapshot.reason)
        assertEquals("", snapshot.condition)
    }

    @Test
    fun `low paper and a warning are a word, not a block`() {
        // Deliberately not conditions: a printer that says "paper low" can take the job, and refusing on it would
        // turn a warning into a wall.
        assertEquals(
            QuickPrintTileReason.ONLINE,
            QuickPrintTile.snapshotFor(listOf(printer(paperStatus = "low"))).reason
        )
        assertEquals(
            QuickPrintTileReason.ONLINE,
            QuickPrintTile.snapshotFor(listOf(printer(healthSummary = "warning"))).reason
        )
    }

    @Test
    fun `every condition has its own words, and a name we do not know has none`() {
        // Two surfaces word this - the Quick Settings subtitle and the widget - through one mapping, so this pins
        // that the mapping is total over the conditions and that the three do not share a string. A condition that
        // fell through to a shared fallback would be the same defect as the row: a fact stated as something else.
        val jammed = conditionStringRes(CONDITION_JAMMED)
        val empty = conditionStringRes(CONDITION_PAPER_EMPTY)
        val error = conditionStringRes(CONDITION_ERROR)
        assertNotNull(jammed)
        assertNotNull(empty)
        assertNotNull(error)
        assertEquals(3, setOf(jammed, empty, error).size)
        assertNull(conditionStringRes(""))
        assertNull(conditionStringRes("SOMETHING_NEW"))
    }

    @Test
    fun `the door refuses on a condition it was told about, and carries which one`() {
        val decision = QuickPrintDoor.decide(listOf(printer(paperStatus = "jammed")))
        assertEquals(QuickPrintDoorAnswer.REFUSE, decision.answer)
        assertEquals(QuickPrintTileReason.NEEDS_ATTENTION, decision.reason)
        assertEquals(CONDITION_JAMMED, decision.condition)
    }
}
