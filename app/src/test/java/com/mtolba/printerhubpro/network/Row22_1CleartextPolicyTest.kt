package com.mtolba.printerhubpro.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Row22_1CleartextPolicyTest {
    /**
     * The private-LAN half of this rule is the engine's; a JVM test cannot load it, so the answers come
     * from the shared corpus, which the engine's own test is held to as well.
     */
    @Test fun plainHttpIsAllowedOnlyToPrivateLanHosts() {
        val check = PrivateLanHostCorpus::answer
        assertTrue(CleartextPolicy.allows("http://192.168.1.20/", check))
        assertTrue(CleartextPolicy.allows("http://printer.local:631/ipp/print", check))
        assertFalse(CleartextPolicy.allows("http://example.com/", check))
        assertFalse(CleartextPolicy.allows("http://8.8.8.8/", check))
        assertFalse(CleartextPolicy.allows("http://127.0.0.1/", check))
    }

    @Test fun theCorpusCarriesEveryHostThisTestAsksAbout() {
        listOf("192.168.1.20", "printer.local", "example.com", "8.8.8.8", "127.0.0.1")
            .forEach { host -> assertTrue(host, PrivateLanHostCorpus.knows(host)) }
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
