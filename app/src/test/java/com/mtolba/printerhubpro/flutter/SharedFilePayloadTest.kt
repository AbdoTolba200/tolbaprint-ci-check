package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). Mapper only; the event and the gate flag are untested. */
class SharedFilePayloadTest {
    @Test fun `no file means hasFile false and nothing else`() =
        assertEquals(mapOf<String, Any?>("hasFile" to false), SharedFilePayload.of(0, null, null, null, null, null, null))

    @Test fun `unknown size and blank text stay null`() {
        val m = SharedFilePayload.of(1, "a.pdf", "", null, "PRINTABLE", "", "")
        assertNull(m["sizeBytes"]); assertNull(m["mimeType"]); assertNull(m["label"]); assertNull(m["note"])
        assertEquals(false, m["opensFirstOnly"])
    }

    // 50.34: the page answer rides on the same payload, and an absent one is absent rather than 0.
    @Test fun `a counted page count rides on the payload`() {
        val m = SharedFilePayload.of(1, "a.pdf", "application/pdf", 10L, "PRINTABLE", "PDF", "",
            3, "COUNTED", "")
        assertEquals(3, m["pageCount"])
        assertEquals("COUNTED", m["pageCountStatus"])
        assertNull(m["pageCountNote"])
    }

    @Test fun `an unreadable page count carries its status and no number`() {
        val m = SharedFilePayload.of(1, "a.pdf", "application/pdf", 10L, "PRINTABLE", "PDF", "",
            null, "UNREADABLE", "SecurityException")
        assertNull(m["pageCount"])
        assertEquals("UNREADABLE", m["pageCountStatus"])
        assertEquals("SecurityException", m["pageCountNote"])
    }

    @Test fun `several files are flagged because only the first opens`() =
        assertEquals(true, SharedFilePayload.of(3, "a", "x", 1L, "PRINTABLE", null, null)["opensFirstOnly"])
}
