package com.mtolba.printerhubpro.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 51.73: the predicate "is this a literal address" is a parser, not a character test, and the two
 * places that asked it now ask one parser.
 *
 * What this file witnesses: the spellings the old character test accepted are refused ("::::",
 * "1::2::3", "12345::", nine groups), the address it refused is accepted ("fe80::1%wlan0"), the
 * addresses that must keep working still work, a URL host position takes a bracketed IPv6 literal with
 * its zone encoded and nothing else, and HostShape - the second copy of the same test - refuses what the
 * parser refuses instead of bracketing anything with two colons.
 *
 * The mutation each group is built to catch: putting the character test back into either place turns the
 * first group red, and treating every colon-bearing token as an IPv6 host turns the HostShape group red.
 *
 * Written, not compiled and not run here: there is no Android SDK in this sandbox, so CI's unit-test job
 * is this file's first compile.
 */
class Row51_73IpLiteralTest {

    @Test
    fun theSpellingsTheCharacterTestAcceptedAreNotAddresses() {
        val accepted = listOf(
            "::::",
            "1::2::3",
            "12345::",
            "1:2:3:4:5:6:7:8:9",
            ":1:2:3:4:5:6:7",
            "1:2:3:4:5:6:7:",
            "12345::1",
            "::ffff:10.0.0.256",
            "fe80::1%",
        )
        for (token in accepted) {
            assertFalse("$token is not an address literal", IpLiteral.isLiteral(token))
            assertNull("$token must not stand in a host position", IpLiteral.urlHost(token))
        }
    }

    @Test
    fun theRealAddressTheCharacterTestRefusedIsAnAddress() {
        // A link-local address on a host with more than one interface carries its zone. The old test
        // refused it, so a printer reachable only that way was treated as a name.
        assertTrue(IpLiteral.isLiteral("fe80::1%wlan0"))
        assertTrue(IpLiteral.isHostLiteral("fe80::1%wlan0"))
        assertEquals("fe80::1", IpLiteral.addressOnly("fe80::1%wlan0"))
        assertEquals("wlan0", IpLiteral.zone("fe80::1%wlan0"))
        assertEquals("[fe80::1%25wlan0]", IpLiteral.urlHost("fe80::1%wlan0"))
    }

    @Test
    fun theAddressesThatWorkedKeepWorking() {
        val literals = listOf(
            "192.168.1.20",
            "10.0.2.2",
            "2001:db8::1",
            "::1",
            "::ffff:10.0.0.1",
            "0:0:0:0:0:0:0:1",
            "fe80::1",
        )
        for (token in literals) {
            assertTrue("$token is an address literal", IpLiteral.isLiteral(token))
        }
        assertFalse("a hostname is not an address", IpLiteral.isLiteral("hp-printer"))
        assertFalse("a model name is not an address", IpLiteral.isLiteral("TolbaPrint Lab LP-100"))
        assertFalse(IpLiteral.isLiteral("1:2:3:4:5:6:7"))
    }

    @Test
    fun theUnspecifiedAddressAndLoopbackParseAndAreRefusedAsHosts() {
        // The refusal is this rule's, said out loud, rather than a character test refusing them by luck.
        assertTrue(IpLiteral.isLiteral("::"))
        assertFalse(IpLiteral.isHostLiteral("::"))
        assertTrue(IpLiteral.isLiteral("::1"))
        assertFalse(IpLiteral.isHostLiteral("::1"))
        assertFalse(IpLiteral.isHostLiteral("127.0.0.1"))
        assertFalse(IpLiteral.isHostLiteral("0.0.0.0"))
        assertTrue(IpLiteral.isHostLiteral("192.168.1.20"))
    }

    @Test
    fun aUrlHostPositionTakesABracketedLiteralAndNothingElse() {
        assertEquals("192.168.1.20", IpLiteral.urlHost("192.168.1.20"))
        assertEquals("[2001:db8::1]", IpLiteral.urlHost("2001:db8::1"))
        assertEquals("[2001:db8::1]", IpLiteral.urlHost("[2001:db8::1]"))
        assertNull(IpLiteral.urlHost("::::"))
        assertNull(IpLiteral.urlHost("hp-printer"))
    }

    @Test
    fun hostShapeAsksTheParserInsteadOfBracketingColons() {
        // The second copy of the same defect: anything with two colons was bracketed as an IPv6 host.
        assertNull(HostShape.urlHost("::::"))
        assertNull(HostShape.urlHost("1::2::3"))
        assertFalse(HostShape.isHostShaped("::::"))
        assertEquals("[fe80::1%25wlan0]", HostShape.urlHost("fe80::1%wlan0"))
        assertEquals("[2001:db8::1]", HostShape.urlHost("2001:db8::1"))
        // The name half of the same rule is unchanged.
        assertEquals("hp-printer", HostShape.urlHost("hp-printer"))
        assertEquals("192.168.1.20", HostShape.urlHost("192.168.1.20"))
        assertNull(HostShape.urlHost("TolbaPrint Lab LP-100"))
        assertNull(HostShape.urlHost("printer:631"))
    }
}
