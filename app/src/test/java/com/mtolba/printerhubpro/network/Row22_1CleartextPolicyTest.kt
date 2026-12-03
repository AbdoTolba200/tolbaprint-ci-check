package com.mtolba.printerhubpro.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Row22_1CleartextPolicyTest {
    @Test fun plainHttpIsAllowedOnlyToPrivateLanHosts() {
        assertTrue(CleartextPolicy.allows("http://192.168.1.20/"))
        assertTrue(CleartextPolicy.allows("http://printer.local:631/ipp/print"))
        assertFalse(CleartextPolicy.allows("http://example.com/"))
        assertFalse(CleartextPolicy.allows("http://8.8.8.8/"))
        assertFalse(CleartextPolicy.allows("http://127.0.0.1/"))
    }

    @Test fun httpsIsAlwaysAllowed() {
        assertTrue(CleartextPolicy.allows("https://example.com/"))
    }

    @Test fun otherSchemesAndGarbageAreRefused() {
        assertFalse(CleartextPolicy.allows("ftp://192.168.1.20/"))
        assertFalse(CleartextPolicy.allows("not a url"))
        assertFalse(CleartextPolicy.allows(""))
        assertFalse(CleartextPolicy.allows("http:///path"))
    }
}
