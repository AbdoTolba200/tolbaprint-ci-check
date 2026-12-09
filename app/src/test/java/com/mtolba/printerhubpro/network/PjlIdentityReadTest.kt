package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.network.PjlIdentityReader.IdentityRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.40: "the model name as sent, in any encoding, or say it was not read".
 *
 * The engine answers with three states and four `notRead` kinds, and every one of them has to reach a
 * different sentence. This test pins the mapping and the sentences, so a kind the engine adds later
 * fails here instead of arriving on a card as a blank model field.
 */
class PjlIdentityReadTest {

    @Test
    fun everyStateAndKindFromTheEngineBecomesItsOwnCase() {
        assertEquals(
            IdentityRead.Model("HP LaserJet 400"),
            PjlIdentityReader.parse("""{"state":"read","model":"HP LaserJet 400"}""")
        )
        assertEquals(
            IdentityRead.NamedNothing,
            PjlIdentityReader.parse("""{"state":"namedNothing"}""")
        )
        assertEquals(
            IdentityRead.NoAnswer,
            PjlIdentityReader.parse("""{"state":"notRead","kind":"noAnswer","reason":"nothing came back"}""")
        )
        assertEquals(
            IdentityRead.Unreachable,
            PjlIdentityReader.parse(
                """{"state":"notRead","kind":"unreachable","reason":"connection refused"}"""
            )
        )
        assertEquals(
            IdentityRead.NoHost,
            PjlIdentityReader.parse(
                """{"state":"notRead","kind":"noHost","reason":"the name did not resolve"}"""
            )
        )
        assertEquals(
            IdentityRead.NotDecodable("invalid UTF-8 at byte 12"),
            PjlIdentityReader.parse(
                """{"state":"notRead","kind":"undecodable","reason":"invalid UTF-8 at byte 12"}"""
            )
        )
    }

    @Test
    fun aKindTheAppHasNotBeenTaughtThrowsInsteadOfFallingBack() {
        // A fallthrough here would turn a distinction the engine just made back into the silence this
        // row exists to remove, so the parse refuses to guess.
        val failure = runCatching {
            PjlIdentityReader.parse("""{"state":"notRead","kind":"timedOutMidReply","reason":"..."}""")
        }.exceptionOrNull()
        assertTrue(
            "an unknown kind must throw, was $failure",
            failure is IllegalArgumentException
        )
    }

    @Test
    fun anUnknownStateThrowsAsWell() {
        val failure = runCatching {
            PjlIdentityReader.parse("""{"state":"halfRead","model":""}""")
        }.exceptionOrNull()
        assertTrue("an unknown state must throw, was $failure", failure is IllegalArgumentException)
    }

    @Test
    fun theFourFailuresGetFourDifferentSentencesAndNoneSaysNoModel() {
        val sentences = listOf(
            IdentityRead.NoAnswer,
            IdentityRead.Unreachable,
            IdentityRead.NoHost,
            IdentityRead.NotDecodable("invalid UTF-8 at byte 12")
        ).map { PjlIdentityReader.sentence(it, port = 9100) ?: error("a failure always has a sentence") }

        assertEquals("each failure keeps its own sentence", 4, sentences.toSet().size)
        for (sentence in sentences) {
            assertTrue(
                "a failure must not read as \"no model\": $sentence",
                !sentence.contains("no model")
            )
        }
        assertNotEquals(
            "a silent port is not an unresolvable name",
            PjlIdentityReader.sentence(IdentityRead.NoAnswer),
            PjlIdentityReader.sentence(IdentityRead.NoHost)
        )
    }

    @Test
    fun theSentencesSayWhatHappened() {
        assertNull(
            "the model itself is the display",
            PjlIdentityReader.sentence(IdentityRead.Model("HP LaserJet 400"))
        )
        assertEquals(
            "The device answered the identity check and named no model.",
            PjlIdentityReader.sentence(IdentityRead.NamedNothing)
        )
        assertEquals(
            "Nothing came back on port 9100.",
            PjlIdentityReader.sentence(IdentityRead.NoAnswer)
        )
        assertTrue(
            PjlIdentityReader.sentence(IdentityRead.NotDecodable("invalid UTF-8 at byte 12"))
                .orEmpty()
                .contains("invalid UTF-8 at byte 12")
        )
    }

    @Test
    fun aRefusedRequestIsNotAStatementAboutTheDevice() {
        // The guard decides before the engine is called, so this is Kotlin's own case: we did not ask.
        val notSent = IdentityRead.NotSent("the probe guard refused the request")
        assertEquals(
            "The identity check was not sent: the probe guard refused the request",
            PjlIdentityReader.sentence(notSent)
        )
        assertEquals("", PjlIdentityReader.readInfoId(""))
    }
}
