package com.mtolba.printerhubpro.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 51.73, the decision rather than the parse: which token a probe may be aimed at.
 *
 * The callers used to take the first literal and fall back to the first token of any kind, so a
 * token that was neither an address nor a name was probed as if it were one, and the parser's answer
 * never reached the decision. These witnesses hold the decision: a literal wins, a well-formed name
 * is still allowed (a printer known only by its mDNS name is probed by that name), and anything else
 * yields no host at all rather than a guess.
 */
class IpLiteralProbeHostTest {

    @Test
    fun aLiteralWinsOverAName() {
        assertEquals("192.168.1.40", IpLiteral.probeHost(setOf("printer.local", "192.168.1.40")))
        assertEquals("fe80::1%wlan0", IpLiteral.probeHost(setOf("printer.local", "fe80::1%wlan0")))
    }

    @Test
    fun aWellFormedNameIsStillProbed() {
        assertEquals("printer.local", IpLiteral.probeHost(setOf("printer.local")))
        assertEquals("hp-4000.lan", IpLiteral.probeHost(setOf("hp-4000.lan")))
        assertEquals("hp4000", IpLiteral.probeHost(setOf("hp4000")))
    }

    @Test
    fun aMistypedAddressIsNotAimedAt() {
        // These parse as nothing, and none of them is a host name either.
        assertNull(IpLiteral.probeHost(setOf("1::2::3")))
        assertNull(IpLiteral.probeHost(setOf("::::")))
        assertNull(IpLiteral.probeHost(setOf("12345::")))
        assertNull(IpLiteral.probeHost(setOf("1:2:3:4:5:6:7:8:9")))
    }

    @Test
    fun aTokenThatIsNeitherIsNotAimedAt() {
        assertNull(IpLiteral.probeHost(setOf("not a host")))
        assertNull(IpLiteral.probeHost(setOf("http://192.168.1.40/")))
        assertNull(IpLiteral.probeHost(setOf("-leading-hyphen")))
        assertNull(IpLiteral.probeHost(emptySet()))
        assertNull(IpLiteral.probeHost(setOf("   ")))
    }

    @Test
    fun anAddressThatParsesButIsRefusedAsAHostIsNotAimedAt() {
        // Loopback and the unspecified address parse; they are not printers.
        assertNull(IpLiteral.probeHost(setOf("127.0.0.1")))
        assertNull(IpLiteral.probeHost(setOf("::1")))
        assertNull(IpLiteral.probeHost(setOf("0.0.0.0")))
    }
}
