package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.UndoHoldRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 7f6: the contract constants and the emitters are checked against each other, not only against their
 * own literals. If someone renames an enum value in UndoHoldRegistry, this fails.
 */
class UndoCodeCrossCheckTest {

    @Test
    fun `the hold state constants are the registry's State names`() {
        val names = UndoHoldRegistry.State.values().map { it.name }.toSet()
        val constants = mapOf(
            "HELD" to FlutterUiBridgeContract.UndoHoldState.HELD,
            "DISPATCHING" to FlutterUiBridgeContract.UndoHoldState.DISPATCHING,
            "DISPATCHED" to FlutterUiBridgeContract.UndoHoldState.DISPATCHED,
            "CANCELLED" to FlutterUiBridgeContract.UndoHoldState.CANCELLED,
            "FAILED" to FlutterUiBridgeContract.UndoHoldState.FAILED
        )
        for ((name, constant) in constants) {
            assertEquals("constant for $name drifted from the enum", name, constant)
            assertTrue("$name is no longer a State", name in names)
        }
    }

    @Test
    fun `the undo outcome constants are the registry's UndoOutcome names`() {
        val names = UndoHoldRegistry.UndoOutcome.values().map { it.name }.toSet()
        assertEquals(FlutterUiBridgeContract.ErrorCodes.UNDO_ALREADY_DISPATCHED, "ALREADY_DISPATCHED")
        assertEquals(FlutterUiBridgeContract.ErrorCodes.UNDO_UNKNOWN_HOLD, "UNKNOWN_HOLD")
        assertTrue("ALREADY_DISPATCHED is no longer an UndoOutcome", "ALREADY_DISPATCHED" in names)
        assertTrue("UNKNOWN_HOLD is no longer an UndoOutcome", "UNKNOWN_HOLD" in names)
        assertTrue("CANCELLED is no longer an UndoOutcome", "CANCELLED" in names)
        // The state string for an undone hold and the outcome string for it are the same word.
        assertEquals(FlutterUiBridgeContract.UndoHoldState.CANCELLED, "CANCELLED")
        assertTrue("FAILED_AFTER_DISPATCH must exist", "FAILED_AFTER_DISPATCH" in names)
        assertTrue("FAILED_BEFORE_DISPATCH must not come back", "FAILED_BEFORE_DISPATCH" !in names)
    }
}
