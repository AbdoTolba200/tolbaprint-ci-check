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

    @Test fun aDeclaredHoldIsRequestedWithNoCredentials() {
        // 51.87: the intent has to stand on its own. put() rejects empty values on purpose, so a refused
        // or still-undecided hold used to leave nothing behind and the submit gate read the job as an
        // ordinary print.
        val s = store()
        assertTrue(s.declareHold("h1"))
        assertTrue(s.wasRequested("h1"))
        assertNull(s.peek("h1"))
        assertFalse("a blank trace id is not a request", s.declareHold(""))
        now += 10_000
        assertTrue("a declared hold is never purged", s.wasRequested("h1"))
        s.clear("h1")
        assertFalse(s.wasRequested("h1"))
    }

    @Test fun aFullRegistryRefusesTheNewRequestAndForgetsNothing() {
        // 51.87: capacity used to evict the oldest request, which forgot an outstanding hold - and a
        // forgotten hold reads as "no secure print involved", so that job went out as an ordinary print.
        val s = store()
        for (i in 0 until 200) assertTrue(s.declareHold("h$i"))
        assertTrue(s.isFull())
        assertFalse("a full registry refuses rather than forgetting a live hold", s.declareHold("overflow"))
        assertFalse(s.wasRequested("overflow"))
        assertTrue("the first request is still there", s.wasRequested("h0"))
        assertTrue("so is the last", s.wasRequested("h199"))
        // A slot comes back when the job settles, and then a new request fits.
        s.clear("h0")
        assertTrue(s.declareHold("overflow"))
    }

    @Test fun aFullRegistryRefusesNewCredentialsToo() {
        val s = store()
        for (i in 0 until 200) s.declareHold("h$i")
        assertFalse("credentials for an unrecorded id are refused, not stored", s.put("overflow", "1234"))
        assertFalse(s.wasRequested("overflow"))
        assertTrue("and nothing was evicted to make room", s.wasRequested("h0"))
        // An id already recorded can still take its values.
        assertTrue(s.put("h5", "1234"))
        assertEquals("1234", s.peek("h5")!!.pin)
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
