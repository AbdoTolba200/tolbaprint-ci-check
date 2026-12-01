package com.mtolba.printerhubpro.brain.ui

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainUiBridgeTypedRequestTest {
    @After
    fun reset() {
        BrainUiBridge.port = null
    }

    private class FakePort(
        var reading: TextInterpretationView? = null,
        var fault: FaultView? = null,
        var suggestion: SuggestionView? = null,
    ) : BrainUiPort {
        var lastText: String? = null
        var lastCurrent: Map<String, String>? = null
        var lastJob: String? = null
        override suspend fun suggestSettings(printerId: String, fileFormat: String?, pageCount: Int?, kind: String?) = suggestion
        override suspend fun explainFault(printerId: String): FaultView? = null
        override suspend fun explainJobFailure(jobId: String): FaultView? {
            lastJob = jobId
            return fault
        }
        override suspend fun interpretRequest(
            printerId: String,
            text: String,
            current: Map<String, String>,
            fileFormat: String?,
            pageCount: Int?,
            kind: String?,
        ): TextInterpretationView? {
            lastText = text
            lastCurrent = current
            return reading
        }
        override suspend fun listSaved() = SavedListView(emptyList(), 0)
        override suspend fun deleteSaved(id: String) = true
        override suspend fun resetSaved() = true
    }

    private fun call(method: String, vararg args: Pair<String, Any?>) =
        runBlocking { BrainUiBridge.handle(method, mapOf(*args)) }

    @Test fun interpretReadsTheTextAndAnswersWithChangedFieldsOnly() {
        val port = FakePort(reading = TextInterpretationView(mapOf("colorMode" to "MONO", "copies" to "3"), "request"))
        BrainUiBridge.port = port
        val r = call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "  اطبع ٣ نسخ ابيض واسود  ")
        assertEquals(true, r["ok"])
        assertEquals("اطبع ٣ نسخ ابيض واسود", port.lastText)
        assertEquals(mapOf("colorMode" to "MONO", "copies" to "3"), r["values"])
        assertEquals("request", r["reason"])
    }

    @Test fun interpretRefusesStaplingOutLoudAndNeverReachesThePort() {
        val port = FakePort(reading = TextInterpretationView(mapOf("copies" to "2"), "request"))
        BrainUiBridge.port = port
        val r = call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "اطبع نسختين ودبسهم")
        assertEquals(false, r["ok"])
        assertEquals(listOf(mapOf("key" to "staple", "code" to "NOT_SUPPORTED")), r["refusals"])
        assertEquals(null, port.lastText)
        val e = call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "2 copies stapled")
        assertEquals(listOf(mapOf("key" to "staple", "code" to "NOT_SUPPORTED")), e["refusals"])
    }

    @Test fun interpretAsksForTheDuplexEdgeAndNeverReachesThePort() {
        val port = FakePort(reading = TextInterpretationView(mapOf("duplexMode" to "DUPLEX_LONG"), "request"))
        BrainUiBridge.port = port
        val r = call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "print duplex")
        assertEquals(false, r["ok"])
        assertEquals("duplexMode", r["clarify"])
        assertEquals(null, port.lastText)
        val a = call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "عايز دوبلكس")
        assertEquals(false, a["ok"])
        assertEquals("duplexMode", a["clarify"])
        assertEquals(null, port.lastText)
    }

    @Test fun interpretStillReadsDuplexWhenTheEdgeIsNamed() {
        val port = FakePort(reading = TextInterpretationView(mapOf("duplexMode" to "DUPLEX_SHORT"), "request"))
        BrainUiBridge.port = port
        val r = call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "duplex short edge")
        assertEquals(true, r["ok"])
        assertEquals(mapOf("duplexMode" to "DUPLEX_SHORT"), r["values"])
    }

    @Test fun interpretStillAnswersAnOrdinaryRequest() {
        BrainUiBridge.port = FakePort(reading = TextInterpretationView(mapOf("copies" to "2"), "request"))
        val r = call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "2 copies")
        assertEquals(true, r["ok"])
    }

    @Test fun interpretDropsKeysThatAreNotDraftFields() {
        val port = FakePort(
            reading = TextInterpretationView(
                mapOf("colorMode" to "MONO", "printerId" to "p1", "text" to "the words the user typed"),
                "request",
            ),
        )
        BrainUiBridge.port = port
        val r = call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "اطبع")
        assertEquals(mapOf("colorMode" to "MONO"), r["values"])
    }

    @Test fun interpretRefusesBlankAndOverlongText() {
        val port = FakePort(reading = TextInterpretationView(mapOf("colorMode" to "MONO"), "request"))
        BrainUiBridge.port = port
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "   ")["error"])
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "x".repeat(281))["error"])
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1")["error"])
        assertEquals(null, port.lastText)
    }

    @Test fun interpretAcceptsTheLongestAllowedText() {
        val port = FakePort(reading = TextInterpretationView(mapOf("colorMode" to "MONO"), "request"))
        BrainUiBridge.port = port
        assertEquals(true, call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "x".repeat(280))["ok"])
    }

    @Test fun interpretPassesOnlyDraftKeys() {
        val port = FakePort(reading = TextInterpretationView(mapOf("paperSize" to "A5"), "printer"))
        BrainUiBridge.port = port
        call(
            BrainUiBridge.METHOD_INTERPRET_REQUEST,
            "printerId" to "p1",
            "text" to "A5",
            "current" to mapOf("paperSize" to "A4", "colorMode" to "COLOR", "copies" to 2, "bogus" to "x", "printerId" to "p9")
        )
        assertEquals(mapOf("paperSize" to "A4", "colorMode" to "COLOR", "copies" to "2"), port.lastCurrent)
    }

    @Test fun nothingToChangeIsNone() {
        BrainUiBridge.port = FakePort(reading = TextInterpretationView(emptyMap(), "request"))
        val r = call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p1", "text" to "اطبع")
        assertEquals(false, r["ok"])
        assertEquals("NONE", r["error"])
    }

    @Test fun aBadPrinterIdIsRefusedBeforeTheTextIsRead() {
        val port = FakePort(reading = TextInterpretationView(mapOf("colorMode" to "MONO"), "request"))
        BrainUiBridge.port = port
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_INTERPRET_REQUEST, "printerId" to "p 1", "text" to "اطبع")["error"])
        assertEquals(null, port.lastText)
    }

    @Test fun jobFailureNeedsAJobIdAndKeepsTheFaultShape() {
        val port = FakePort(fault = FaultView("PAPER_JAMMED", listOf("CLEAR_JAM", "not a key")))
        BrainUiBridge.port = port
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_EXPLAIN_JOB_FAILURE)["error"])
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_EXPLAIN_JOB_FAILURE, "jobId" to "../x")["error"])
        val r = call(BrainUiBridge.METHOD_EXPLAIN_JOB_FAILURE, "jobId" to "j1")
        assertEquals(true, r["ok"])
        assertEquals("PAPER_JAMMED", r["faultKey"])
        assertEquals(listOf("CLEAR_JAM"), r["actionKeys"])
        assertEquals("j1", port.lastJob)
    }

    @Test fun noJobAnswerIsNone() {
        BrainUiBridge.port = FakePort(fault = null)
        assertEquals("NONE", call(BrainUiBridge.METHOD_EXPLAIN_JOB_FAILURE, "jobId" to "j1")["error"])
    }

    @Test fun aSuggestionCarriesTheDocumentKind() {
        BrainUiBridge.port = FakePort(suggestion = SuggestionView(mapOf("colorMode" to "MONO"), "history", "photo"))
        assertEquals("photo", call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1")["docKind"])
        BrainUiBridge.port = FakePort(suggestion = SuggestionView(mapOf("colorMode" to "MONO"), "history", "made up"))
        assertEquals(null, call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1")["docKind"])
    }

    @Test fun theNewMethodsStillCannotSubmitAPrint() {
        assertTrue(BrainUiBridge.METHODS.none { it.contains("print", ignoreCase = true) || it.contains("submit", ignoreCase = true) })
        assertFalse("grantCloudConsent" in BrainUiBridge.METHODS)
    }
}
