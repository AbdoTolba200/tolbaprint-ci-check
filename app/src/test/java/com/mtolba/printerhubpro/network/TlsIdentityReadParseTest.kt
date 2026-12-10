package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * 51.40 for the certificate read: the engine's state, as this app reads it.
 *
 * The distinction the row is about lives here as well as in the record, because a refused port and a
 * device that answered and named nothing must never collapse into one case on the way in. This needs no
 * engine and no socket - it is the boundary lane's half of the contract, and the Rust side pins the
 * same literals in the_identity_read_states_serialize_to_the_literals_the_app_parses.
 */
class TlsIdentityReadParseTest {

    @Test
    fun aRefusedPortIsUnreachableAndNotADeviceThatNamedNothing() {
        val unreachable = TlsIdentityReader.parse(
            """{"state":"notRead","kind":"unreachable","reason":"connect failed (Connection refused)"}"""
        )
        assertEquals(TlsIdentityReader.TlsIdentityRead.Unreachable, unreachable)
        assertNotEquals(
            "a refused port is not the same record as a device that answered and named nothing",
            TlsIdentityReader.TlsIdentityRead.NamedNothing,
            unreachable
        )
    }

    @Test
    fun aDeviceThatAnsweredAndNamedNothingIsItsOwnCase() {
        assertEquals(
            TlsIdentityReader.TlsIdentityRead.NamedNothing,
            TlsIdentityReader.parse("""{"state":"namedNothing"}""")
        )
    }

    @Test
    fun everyNotReadKindHasACaseAndNoneOfThemIsNoIdentity() {
        val kinds = mapOf(
            "noAnswer" to TlsIdentityReader.TlsIdentityRead.NoAnswer,
            "unreachable" to TlsIdentityReader.TlsIdentityRead.Unreachable,
            "noHost" to TlsIdentityReader.TlsIdentityRead.NoHost
        )
        for ((kind, expected) in kinds) {
            assertEquals(
                expected,
                TlsIdentityReader.parse("""{"state":"notRead","kind":""" + kind + ""","reason":"prose"}""")
            )
        }
        assertEquals(
            TlsIdentityReader.TlsIdentityRead.NotDecodable("the handshake bytes could not be processed"),
            TlsIdentityReader.parse(
                """{"state":"notRead","kind":"undecodable","reason":"the handshake bytes could not be processed"}"""
            )
        )
    }

    @Test
    fun aCertificateThatNamesSomethingIsAnIdentity() {
        val read = TlsIdentityReader.parse(
            """{"state":"read","commonName":"EPSON ET-2750 Series","organization":"Seiko Epson"}"""
        )
        assertEquals(
            TlsIdentityReader.TlsIdentityRead.Identity(
                TlsIdentityReader.TlsIdentity(
                    commonName = "EPSON ET-2750 Series",
                    organization = "Seiko Epson"
                )
            ),
            read
        )
    }

    @Test
    fun aStateOrKindThisAppDoesNotKnowIsLoudRatherThanBlank() {
        assertThrows(IllegalArgumentException::class.java) {
            TlsIdentityReader.parse("""{"state":"refusedByGuard"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            TlsIdentityReader.parse("""{"state":"notRead","kind":"timeout","reason":"prose"}""")
        }
    }
}
