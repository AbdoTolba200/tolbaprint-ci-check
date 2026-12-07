package com.mtolba.printerhubpro.brain.ui

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A typed question gets its answer through the bridge map. The reply has empty values and no ask, which used to
 * hit the NONE return, so the host said ok:false and the screen showed nothing. These pin the key name the Dart
 * side reads (`answer`) and the three cases around it.
 */
class BrainUiBridgeQuestionAnswerTest {
    @After
    fun reset() {
        BrainUiBridge.port = null
    }

    private class FakePort(var reading: TextInterpretationView?) : BrainUiPort {
        override suspend fun suggestSettings(printerId: String, fileFormat: String?, pageCount: Int?, kind: String?) = null
        override suspend fun explainFault(printerId: String): FaultView? = null
        override suspend fun interpretRequest(
            printerId: String,
            text: String,
            current: Map<String, String>,
            fileFormat: String?,
            pageCount: Int?,
            kind: String?,
        ): TextInterpretationView? = reading
        override suspend fun listSaved() = SavedListView(emptyList(), 0)
        override suspend fun deleteSaved(id: String) = true
        override suspend fun resetSaved() = true
    }

    private fun interpret(reading: TextInterpretationView?): Map<String, Any?> {
        BrainUiBridge.port = FakePort(reading)
        return runBlocking {
            BrainUiBridge.handle(BrainUiBridge.METHOD_INTERPRET_REQUEST, mapOf("printerId" to "p1", "text" to "how is the paper?"))
        }
    }

    @Test fun aQuestionAnswerTravelsInTheMapAndTheRequestIsOk() {
        val r = interpret(TextInterpretationView(emptyMap(), "question", answer = "Paper: ready."))
        assertEquals(true, r["ok"])
        assertEquals("Paper: ready.", r["answer"])
        assertTrue(r["answer"] is String)
        assertEquals(emptyMap<String, String>(), r["values"])
        assertEquals(false, r["overwriteAsk"])
    }

    @Test fun aBlankAnswerWithNothingElseStillFailsAsNone() {
        val r = interpret(TextInterpretationView(emptyMap(), "question", answer = "   "))
        assertEquals(false, r["ok"])
        assertEquals("NONE", r["error"])
        assertFalse(r.containsKey("answer"))
    }

    @Test fun noAnswerAtAllStillFailsAsNone() {
        val r = interpret(TextInterpretationView(emptyMap(), "request"))
        assertEquals(false, r["ok"])
        assertEquals("NONE", r["error"])
    }

    @Test fun anOrdinaryReadingCarriesNoAnswerKey() {
        val r = interpret(TextInterpretationView(mapOf("colorMode" to "MONO"), "request"))
        assertEquals(true, r["ok"])
        assertFalse(r.containsKey("answer"))
    }

    /**
     * The ask the adapter builds has to survive the bridge. The sheet applies nothing without
     * `overwriteAsk`, and the Flutter tests feed that map themselves, so a dropped or renamed key
     * here would be silent on both sides: the screen would apply the model's proposal unasked.
     */
    @Test fun anAskNamesTheKeysItWouldOverwrite() {
        val r = interpret(
            TextInterpretationView(
                mapOf("colorMode" to "MONO"),
                "request",
                overwriteAsk = listOf("colorMode")
            )
        )
        assertEquals(true, r["ok"])
        assertEquals(mapOf("ask" to true, "keys" to listOf("colorMode")), r["overwriteAsk"])
        assertEquals(mapOf("colorMode" to "MONO"), r["values"])
        assertFalse("an ask is not an answer", r.containsKey("answer"))
    }

    /** An ask that kept every setting still asks: true, not an empty map and not false. */
    @Test fun anAskThatChangesNothingIsStillAnAsk() {
        val r = interpret(TextInterpretationView(emptyMap(), "request", overwriteAsk = emptyList()))
        assertEquals(true, r["ok"])
        assertEquals(true, r["overwriteAsk"])
    }

    @Test fun aBlankAnswerBesideRealValuesIsDroppedNotSent() {
        val r = interpret(TextInterpretationView(mapOf("colorMode" to "MONO"), "request", answer = ""))
        assertEquals(true, r["ok"])
        assertFalse(r.containsKey("answer"))
    }
}
