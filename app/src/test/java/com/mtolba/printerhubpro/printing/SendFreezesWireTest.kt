package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.network.PrinterSendFreeze
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Row 34.13, the half that had no witness: the refusal at the wire.
 *
 * FrozenPrinterAdmissionTest holds the queue entrance. This holds the IPP site: a frozen printer's send is refused
 * with PRINTER_SENDS_FROZEN and carries the NOT_ASSUMED sentence, a resend the user confirmed passes, and the freeze
 * lifts itself when it expires.
 *
 * Mutations that must turn this red: return null from wireFreeze regardless of the freeze; drop the resendConfirmed
 * argument from its condition; ignore the expiry inside PrinterSendFreeze.active.
 */
class SendFreezesWireTest {
    @Before
    fun clearRegistry() {
        PrinterSendFreeze.clearForTest()
    }

    private fun freezesAt(nowMs: Long) = SendFreezes(PrintJobQueue(), { nowMs })

    @Test
    fun `a frozen printer is refused at the wire and told what was not assumed`() {
        val freezes = freezesAt(1_000L)
        freezes.freeze("p1", "did not answer")
        val frozen = freezes.wireFreeze("p1", resendConfirmed = false)
        assertNotNull("a frozen printer must be refused at the wire", frozen)
        assertEquals("did not answer", frozen!!.reason)
        assertTrue(freezes.wireRefusalText(frozen).contains(PrinterSendFreeze.NOT_ASSUMED))
        assertTrue(freezes.wireRefusalText(frozen).contains("did not answer"))
    }

    @Test
    fun `a resend the user confirmed passes the wire gate`() {
        val freezes = freezesAt(1_000L)
        freezes.freeze("p1", "the last job's outcome is unknown")
        assertNull(freezes.wireFreeze("p1", resendConfirmed = true))
    }

    @Test
    fun `an unfrozen printer passes`() {
        assertNull(freezesAt(1_000L).wireFreeze("p1", resendConfirmed = false))
    }

    @Test
    fun `the freeze lifts itself when it expires`() {
        val frozenAt = 1_000L
        freezesAt(frozenAt).freeze("p1", "did not answer")
        assertNull(
            freezesAt(frozenAt + PrinterSendFreeze.DEFAULT_TTL_MS).wireFreeze("p1", resendConfirmed = false)
        )
    }
}
