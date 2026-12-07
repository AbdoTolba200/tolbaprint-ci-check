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
     * The setting the print flow refused reaches the screen as a refusal, not as nothing. Without this the
     * reply was `{ok: false, error: NONE}` and the screen said it could not match the words to a setting - a
     * sentence that blames the person for the printer's limit.
     */
    @Test fun aRefusedSettingTravelsAsARefusalWithItsCodeAndIsNotOk() {
        val r = interpret(
            TextInterpretationView(
                emptyMap(),
                "printer",
                refused = mapOf("colorMode" to "COLOR"),
                refusalCode = "NOT_SUPPORTED"
            )
        )
        assertEquals(false, r["ok"])
        assertFalse("a refusal is not the not-understood code", r.containsKey("error"))
        assertEquals(emptyMap<String, String>(), r["values"])
        val refusals = r["refusals"] as List<*>
        assertEquals(1, refusals.size)
        val only = refusals.first() as Map<*, *>
        assertEquals("colorMode", only["key"])
        assertEquals("COLOR", only["requested"])
        assertEquals("NOT_SUPPORTED", only["code"])
    }

    /** A gate that rejected the suggestion outright names its own code, and the screen has a sentence for it. */
    @Test fun aGateRejectionCarriesItsOwnCode() {
        val r = interpret(
            TextInterpretationView(
                emptyMap(),
                "printer",
                refused = mapOf("colorMode" to "COLOR"),
                refusalCode = "GATE_REJECTED"
            )
        )
        val only = (r["refusals"] as List<*>).first() as Map<*, *>
        assertEquals("GATE_REJECTED", only["code"])
    }

    /** A reading that carried one value and refused another still applies the value it carried. */
    @Test fun aPartialReadingAppliesWhatItCarriedAndStillNamesTheRefusal() {
        val r = interpret(
            TextInterpretationView(
                mapOf("quality" to "HIGH"),
                "request",
                refused = mapOf("colorMode" to "COLOR"),
                refusalCode = "NOT_SUPPORTED"
            )
        )
        assertEquals("the value it carried is applied, so the reply stays ok", true, r["ok"])
        assertEquals(mapOf("quality" to "HIGH"), r["values"])
        assertEquals(1, (r["refusals"] as List<*>).size)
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
