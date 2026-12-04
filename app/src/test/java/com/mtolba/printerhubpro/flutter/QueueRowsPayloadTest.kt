package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class QueueRowsPayloadTest {
    private fun row(percent: Any?, reason: Any?) = mapOf(
        "id" to "k1", "printerId" to "p1", "state" to "QUEUED", "priority" to "NORMAL",
        "percent" to percent, "progressSource" to "NONE", "printerFrozen" to false, "frozenReason" to reason
    )

    @Test fun nullPercentAndNullReasonAreAbsentNotZero() {
        val r = QueueRowsPayload.of(mapOf("ok" to true, "rows" to listOf(row(null, null))))
        val out = (r["rows"] as List<*>)[0] as Map<*, *>
        assertFalse(out.containsKey("percent"))
        assertFalse(out.containsKey("frozenReason"))
        assertEquals(setOf("id", "printerId", "state", "priority", "progressSource", "printerFrozen"), out.keys)
        assertEquals(true, r["ok"])
    }

    @Test fun presentValuesKeptExactly() {
        val r = QueueRowsPayload.of(mapOf("ok" to true, "rows" to listOf(row(42, "no answer"))))
        val out = (r["rows"] as List<*>)[0] as Map<*, *>
        assertEquals(42, out["percent"])
        assertEquals("no answer", out["frozenReason"])
        assertEquals("QUEUED", out["state"])
        assertEquals(false, out["printerFrozen"])
    }

    @Test fun emptyQueueIsOkWithNoRows() {
        assertEquals(mapOf("ok" to true, "rows" to emptyList<Any>()), QueueRowsPayload.of(mapOf("ok" to true, "rows" to emptyList<Any>())))
    }
}
