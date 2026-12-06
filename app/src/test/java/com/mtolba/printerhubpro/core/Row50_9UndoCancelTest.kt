package com.mtolba.printerhubpro.core

import android.content.Context
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Row 50.9, the clause "cancelling inside the window sends nothing and is not recorded as a failure".
 * This test covers that clause only. It does not cover "removed from the queue" (a held job is never
 * in the queue: the send happens inside the dispatch lambda, after the timer wins) and it does not
 * cover any history entry for a cancelled job (no code writes one).
 *
 * The assertions are on the registry state and on whether the dispatch lambda ran. Nothing here
 * reads the undo card.
 *
 * Until now UndoHoldRegistryTest only covered claim() concurrency; undo() had no test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row50_9UndoCancelTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun heldIds(): String =
        context.getSharedPreferences("undo_holds", Context.MODE_PRIVATE).getString("held", "[]").orEmpty()

    /**
     * Fails at UndoHoldRegistry.kt:131 (compareAndSet HELD to CANCELLED) if undo stops winning the
     * boundary: the state would not read CANCELLED. Fails at :89 (the timer's compareAndSet) if the
     * timer is allowed to dispatch a cancelled hold: the lambda would run after the delay and
     * dispatchCalls would be 1.
     */
    @Test
    fun `a cancel inside the window sends nothing`() {
        val dispatchCalls = AtomicInteger(0)
        val entry = UndoHoldRegistry.hold(
            context = context,
            holdId = "HOLD_row50_9_cancel",
            label = "doc.pdf",
            printerName = "Printer",
            delayMs = 400L,
            onCancel = {},
            dispatch = {
                dispatchCalls.incrementAndGet()
                UndoDispatchResult.success()
            }
        )
        assertEquals(UndoHoldRegistry.State.HELD, entry.state.get())

        val outcome = UndoHoldRegistry.undo(context, "HOLD_row50_9_cancel")

        assertEquals(UndoHoldRegistry.UndoOutcome.CANCELLED, outcome)
        assertEquals(UndoHoldRegistry.State.CANCELLED, entry.state.get())
        // Wait well past the delay: a timer that ignored the cancel would have dispatched by now.
        Thread.sleep(1_000L)
        assertEquals("the dispatch lambda must never run after a cancel", 0, dispatchCalls.get())
        assertEquals(UndoHoldRegistry.State.CANCELLED, entry.state.get())
    }

    /**
     * Fails at UndoHoldRegistry.kt:131-134 if cancelling moved the hold into FAILED or fired the
     * failure callback; fails at :100-101 if the failure callback is no longer limited to FAILED.
     * A second tap stays CANCELLED (the idempotent branch of undo()).
     */
    @Test
    fun `a cancelled hold is not a failure and raises no failure event`() {
        val failures = AtomicInteger(0)
        val cancelled = AtomicInteger(0)
        val entry = UndoHoldRegistry.hold(
            context = context,
            holdId = "HOLD_row50_9_nofail",
            label = "doc.pdf",
            printerName = "Printer",
            delayMs = 400L,
            onCancel = { cancelled.incrementAndGet() },
            dispatch = { UndoDispatchResult.success() },
            onFailed = { _, _ -> failures.incrementAndGet() }
        )

        assertEquals(UndoHoldRegistry.UndoOutcome.CANCELLED, UndoHoldRegistry.undo(context, "HOLD_row50_9_nofail"))
        assertEquals(UndoHoldRegistry.UndoOutcome.CANCELLED, UndoHoldRegistry.undo(context, "HOLD_row50_9_nofail"))
        Thread.sleep(1_000L)

        assertNotEquals(UndoHoldRegistry.State.FAILED, entry.state.get())
        assertEquals(UndoHoldRegistry.State.CANCELLED, entry.state.get())
        assertEquals("no failure event for a deliberate cancel", 0, failures.get())
        assertEquals("the cancel cleanup ran exactly once", 1, cancelled.get())
        assertEquals("CANCELLED", UndoHoldRegistry.state("HOLD_row50_9_nofail")["state"])
    }

    /**
     * Fails at UndoHoldRegistry.kt:132 (persistRemove in undo) if the pending record is left behind:
     * after a restart takeDropped() would then report a job the user cancelled as "dropped, not
     * printed". Also proves the hold was recorded in the first place, so the absence is not vacuous.
     */
    @Test
    fun `a cancel clears the pending record so a restart does not report it as dropped`() {
        UndoHoldRegistry.hold(
            context = context,
            holdId = "HOLD_row50_9_persist",
            label = "doc.pdf",
            printerName = "Printer",
            delayMs = 5_000L,
            onCancel = {},
            dispatch = { UndoDispatchResult.success() }
        )
        assertTrue("the hold must be recorded while held: ${heldIds()}", heldIds().contains("HOLD_row50_9_persist"))

        UndoHoldRegistry.undo(context, "HOLD_row50_9_persist")

        assertFalse("pending record left behind: ${heldIds()}", heldIds().contains("HOLD_row50_9_persist"))
    }

    /**
     * Control: without a cancel the same wiring dispatches, so "the lambda never ran" above means the
     * cancel stopped it and not that the lambda was never reachable. Fails at :89 if the timer stops
     * dispatching at all.
     */
    @Test
    fun `without a cancel the held job is dispatched when the window ends`() {
        val ran = CountDownLatch(1)
        val entry = UndoHoldRegistry.hold(
            context = context,
            holdId = "HOLD_row50_9_control",
            label = "doc.pdf",
            printerName = "Printer",
            delayMs = 100L,
            onCancel = {},
            dispatch = {
                ran.countDown()
                UndoDispatchResult.success()
            }
        )
        assertTrue("the dispatch lambda should run after the delay", ran.await(5, TimeUnit.SECONDS))
        val deadline = System.currentTimeMillis() + 5_000L
        while (entry.state.get() == UndoHoldRegistry.State.DISPATCHING && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        assertEquals(UndoHoldRegistry.State.DISPATCHED, entry.state.get())
        assertEquals(UndoHoldRegistry.UndoOutcome.ALREADY_DISPATCHED, UndoHoldRegistry.undo(context, "HOLD_row50_9_control"))
    }
}
