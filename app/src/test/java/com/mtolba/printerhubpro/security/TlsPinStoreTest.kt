package com.mtolba.printerhubpro.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TlsPinStoreTest {
    private val a = "ab".repeat(32)
    private val b = "cd".repeat(32)

    @Test fun `decide covers every state`() {
        assertEquals(TlsPinStore.State.NO_CERT_SEEN, TlsPinStore.decide("", ""))
        assertEquals(TlsPinStore.State.NOT_PINNED, TlsPinStore.decide("", a))
        assertEquals(TlsPinStore.State.PINNED_MATCH, TlsPinStore.decide(a, a.uppercase()))
        assertEquals(TlsPinStore.State.PINNED_CHANGED, TlsPinStore.decide(a, b))
        assertEquals(TlsPinStore.State.PINNED_NOT_SEEN, TlsPinStore.decide(a, ""))
    }

    @Test fun `fingerprint normalisation and validation`() {
        val colon = a.chunked(2).joinToString(":").uppercase()
        assertEquals(a, TlsPinStore.normalize(colon))
        assertTrue(TlsPinStore.isValid(colon))
        assertFalse(TlsPinStore.isValid("abcd"))
        assertFalse(TlsPinStore.isValid("zz".repeat(32)))
    }

    @Test fun `key is host lowercase with port`() {
        assertEquals("printer.local:631", TlsPinStore.key(" Printer.Local. ", 631))
    }
}
