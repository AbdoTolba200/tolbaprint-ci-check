package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.JobCentre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReprintGateTest {
    private fun d(allowed: Boolean, confirm: Boolean) = JobCentre.ReprintDecision(allowed, confirm, "reason")

    @Test fun `a refused decision is refused with its own reason before any lookup`() {
        val r = ReprintGate.beforeProbe(d(false, false), confirmed = true)
        assertEquals(ReprintGate.REPRINT_NOT_ALLOWED, r?.code)
        assertEquals("reason", r?.message)
    }

    @Test fun `a possible duplicate needs the explicit confirmation and passes with it`() {
        assertEquals(ReprintGate.REPRINT_NEEDS_CONFIRMATION, ReprintGate.beforeProbe(d(true, true), confirmed = false)?.code)
        assertNull(ReprintGate.beforeProbe(d(true, true), confirmed = true))
    }

    @Test fun `a job that did not print needs no confirmation`() {
        assertNull(ReprintGate.beforeProbe(d(true, false), confirmed = false))
    }

    @Test fun `only a printer confirmed ONLINE is allowed`() {
        assertTrue(ReprintGate.isConfirmedAvailable("ONLINE"))
        assertTrue(ReprintGate.isConfirmedAvailable(" online "))
        assertNull(ReprintGate.afterProbe("ONLINE"))
    }

    @Test fun `every other state, a blank one and a failed lookup are refused and nothing is claimed`() {
        for (state in listOf("OFFLINE", "BUSY", "DEGRADED", "UNKNOWN", "NOT_REPORTED", "UNSUPPORTED", "", "  ", null)) {
            assertFalse("state=$state", ReprintGate.isConfirmedAvailable(state))
            val r = ReprintGate.afterProbe(state)
            assertNotNull("state=$state", r)
            assertEquals(ReprintGate.PRINTER_NOT_CONFIRMED_AVAILABLE, r?.code)
            assertTrue(r!!.message.contains("Nothing was sent"))
        }
    }

    @Test fun `the refusal names the observed state, and says not read when there is none`() {
        assertTrue(ReprintGate.afterProbe("BUSY")!!.message.contains("BUSY"))
        assertTrue(ReprintGate.afterProbe(null)!!.message.contains("not read"))
    }
}
