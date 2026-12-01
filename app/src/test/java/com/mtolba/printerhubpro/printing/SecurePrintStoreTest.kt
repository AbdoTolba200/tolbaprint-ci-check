package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurePrintStoreTest {
    private var now = 0L
    private fun store(ttl: Long = 1_000, max: Int = 3) = SecurePrintStore(ttl, max) { now }

    @Test fun storesAndReturnsPinForTheTraceId() {
        val s = store()
        assertTrue(s.put("t1", "4821"))
        assertEquals("4821", s.peek("t1")!!.pin)
        assertNull(s.peek("other"))
    }

    @Test fun invalidInputIsRejectedNotAltered() {
        val s = store()
        assertFalse(s.put("", "1234"))
        assertFalse(s.put("t", "12\n34"))
        assertFalse(s.put("t", "caf\u00e9"))
        assertFalse(s.put("t", "x".repeat(256)))
        assertFalse(s.put("t", "1234", "Indefinite"))
        assertFalse(s.put("t", "", ""))
        assertEquals(0, s.size())
    }

    @Test fun holdOnlyEntryIsAllowed() {
        val s = store()
        assertTrue(s.put("t", "", "indefinite"))
        assertEquals("indefinite", s.peek("t")!!.holdUntil)
    }

    @Test fun entriesExpireAndAreCapped() {
        val s = store()
        s.put("a", "1111"); now += 2_000
        assertNull(s.peek("a"))
        s.put("1", "1"); s.put("2", "2"); s.put("3", "3"); s.put("4", "4")
        assertEquals(3, s.size())
        assertNull(s.peek("1"))
    }

    @Test fun clearRemovesAndToStringNeverShowsThePin() {
        val s = store()
        s.put("t", "s3cr3t")
        assertFalse(s.peek("t").toString().contains("s3cr3t"))
        s.clear("t")
        assertNull(s.peek("t"))
    }
}
