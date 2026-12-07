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

    @Test fun `several files are flagged because only the first opens`() =
        assertEquals(true, SharedFilePayload.of(3, "a", "x", 1L, "PRINTABLE", null, null)["opensFirstOnly"])
}
