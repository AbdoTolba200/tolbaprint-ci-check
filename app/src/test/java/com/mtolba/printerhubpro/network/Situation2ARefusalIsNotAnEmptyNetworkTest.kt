package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Situation 2: "the phone is not on a local network" and "the network has no printers" are two
 * different answers, and the screen must not give the same shape of sentence for both.
 *
 * What this witnesses: every refusal the sweep can produce has its own sentence, none of them is the
 * bare code in brackets, and no two refusals share a sentence. A code this build does not know still
 * shows the code, because an unknown refusal that reads like a known one is worse than a machine word.
 */
class Situation2ARefusalIsNotAnEmptyNetworkTest {

    private val known = listOf(
        "NO_USABLE_INTERFACE",
        "ENGINE_UNAVAILABLE",
        "SUBNET_CHOICE_FAILED",
        "NETWORK_NEEDS_CONFIRMATION",
        "NO_SESSION"
    )

    @Test
    fun everyKnownRefusalHasItsOwnSentence() {
        val sentences = known.associateWith { refusalSentence(it, "") }

        sentences.forEach { (code, sentence) ->
            assertTrue("$code must have a sentence", sentence.isNotBlank())
            assertFalse(
                "$code must not reach the person as its bare code",
                sentence.contains("($code)")
            )
        }
        assertEquals(
            "no two refusals may read the same, or the person cannot tell them apart",
            known.size,
            sentences.values.distinct().size
        )
    }

    @Test
    fun noLocalNetworkSaysSoAndSaysWhatToDo() {
        val sentence = refusalSentence("NO_USABLE_INTERFACE", "")

        assertTrue("it says the phone is not on a local network", sentence.contains("شبكة محلية"))
        assertTrue("it says what to do", sentence.contains("أعد البحث"))
    }

    @Test
    fun aRefusalDoesNotReadLikeAnEmptyNetwork() {
        val refusal = refusalSentence("NO_USABLE_INTERFACE", "")
        val empty = scanResultSentence(emptyList(), LanSweep(devices = emptyList()))

        assertFalse(
            "a refused sweep and a swept empty network must not give the same sentence",
            refusal == empty
        )
    }

    @Test
    fun anUnknownRefusalKeepsItsCodeAndDetail() {
        val sentence = refusalSentence("SOMETHING_NEW", "why it happened")

        assertTrue("the code is kept so it can be reported", sentence.contains("SOMETHING_NEW"))
        assertTrue("the detail is kept", sentence.contains("why it happened"))
    }

    @Test
    fun aBlankCodeIsTheNoSessionRefusalRatherThanAnUnknownOne() {
        assertEquals(refusalSentence("NO_SESSION", ""), refusalSentence("", ""))
    }
}
