package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Row 37.5. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class JourneyLogTest {
    @Test
    fun `a new correlation id is valid for the trace id rules and unique`() {
        val a = JourneyLog.newCorrelationId()
        val b = JourneyLog.newCorrelationId()
        assertTrue(TraceIdRules.isValid(a))
        assertNotEquals(a, b)
    }

    @Test
    fun `every step of the journey produces a line carrying the same id`() {
        val id = JourneyLog.newCorrelationId()
        val steps = JourneyLog.Step.values()
        val lines = steps.map { JourneyLog.line(id, it, "ok", printerId = "p1")!! }
        // The count is the enum's own size, not a number to keep in step by hand: what this test is
        // about is that every step produces a line and that no two steps share a name, and a hardcoded
        // 6 turned adding a step into a test edit instead of a fact the test already covers.
        assertEquals(steps.size, lines.size)
        lines.forEach { assertTrue(it.startsWith("journey=$id ")) }
        assertEquals(steps.size, lines.map { it.substringAfter("step=").substringBefore(' ') }.distinct().size)
    }

    @Test
    fun `credentials and secrets are removed from the line`() {
        val line = JourneyLog.line(
            "abc-1", JourneyLog.Step.TRANSPORT, "failed",
            printerId = "ipp://admin:hunter2@192.168.1.5/ipp/print",
            detail = "password=hunter2 token: abc123 Authorization: Bearer xyz pin=1234 status=500"
        )!!
        assertFalse(line.contains("hunter2"))
        assertFalse(line.contains("abc123"))
        assertFalse(line.contains("xyz"))
        assertFalse(line.contains("1234"))
        assertTrue(line.contains("ipp://***@192.168.1.5/ipp/print"))
        assertTrue(line.contains("status=500"))
    }

    @Test
    fun `an invalid or missing correlation id gives no line`() {
        assertNull(JourneyLog.line(null, JourneyLog.Step.UI_SELECTION, "x"))
        assertNull(JourneyLog.line("bad id!", JourneyLog.Step.UI_SELECTION, "x"))
        assertNull(JourneyLog.line("a".repeat(65), JourneyLog.Step.UI_SELECTION, "x"))
    }

    @Test
    fun `newlines cannot split a line`() {
        val line = JourneyLog.line("abc", JourneyLog.Step.UI_RESPONSE, "a\nb", detail = "c\nd")!!
        assertFalse(line.contains('\n'))
    }
}
