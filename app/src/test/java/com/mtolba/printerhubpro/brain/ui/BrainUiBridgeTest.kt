package com.mtolba.printerhubpro.brain.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainUiBridgeTest {
    @After
    fun reset() {
        BrainUiBridge.port = null
    }

    private class FakePort(
        var suggestion: SuggestionView? = null,
        var fault: FaultView? = null,
        var saved: SavedListView = SavedListView(emptyList(), 0),
        var suggestDelayMs: Long = 0,
        var throwOnSuggest: Boolean = false,
        var options: OptionsGuideView? = null,
        var status: StatusSummaryView? = null,
    ) : BrainUiPort {
        val deleted = mutableListOf<String>()
        var resets = 0
        var lastHints: Triple<String?, Int?, String?>? = null
        override suspend fun suggestSettings(
            printerId: String,
            fileFormat: String?,
            pageCount: Int?,
            kind: String?,
        ): SuggestionView? {
            lastHints = Triple(fileFormat, pageCount, kind)
            if (throwOnSuggest) throw IllegalStateException("secret user data")
            if (suggestDelayMs > 0) delay(suggestDelayMs)
            return suggestion
        }
        override suspend fun explainFault(printerId: String) = fault
        override suspend fun explainOptions(printerId: String) = options
        override suspend fun explainStatus(printerId: String) = status
        override suspend fun listSaved() = saved
        override suspend fun deleteSaved(id: String): Boolean { deleted += id; return true }
        override suspend fun resetSaved(): Boolean { resets++; return true }
    }

    private fun call(method: String, vararg args: Pair<String, Any?>) =
        runBlocking { BrainUiBridge.handle(method, mapOf(*args)) }

    @Test fun suggestPassesOptionalDocumentHints() {
        val port = FakePort(suggestion = SuggestionView(mapOf("colorMode" to "MONO"), "history"))
        BrainUiBridge.port = port
        call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1")
        assertEquals(Triple(null, null, null), port.lastHints)
        call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1",
            "fileFormat" to "PDF", "pageCount" to 3, "kind" to "document")
        assertEquals(Triple("pdf", 3, "document"), port.lastHints)
        val r = call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1",
            "fileFormat" to "../x y", "pageCount" to -4, "kind" to "photo")
        assertEquals(true, r["ok"])
        assertEquals(Triple(null, null, null), port.lastHints)
    }

    @Test fun noPortFailsClosed() {
        val r = call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1")
        assertEquals(false, r["ok"])
        assertEquals("UNAVAILABLE", r["error"])
    }

    @Test fun suggestionKeepsOnlyWhitelistedKeys() {
        BrainUiBridge.port = FakePort(
            suggestion = SuggestionView(
                mapOf("colorMode" to "MONO", "copies" to "999", "paperSize" to "", "quality" to "DRAFT"),
                "history",
            ),
        )
        val r = call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1")
        assertEquals(true, r["ok"])
        assertEquals(mapOf("colorMode" to "MONO", "quality" to "DRAFT"), r["values"])
        assertEquals("history", r["reason"])
    }

    @Test fun unknownReasonBecomesHistory() {
        BrainUiBridge.port = FakePort(suggestion = SuggestionView(mapOf("colorMode" to "MONO"), "cloud model said"))
        assertEquals("history", call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1")["reason"])
    }

    @Test fun badPrinterIdIsRejectedBeforeTheBrainSeesIt() {
        val port = FakePort(suggestion = SuggestionView(mapOf("colorMode" to "MONO"), "history"))
        BrainUiBridge.port = port
        for (bad in listOf("", " ", "a b", "x".repeat(200), "p1; DROP", null, 5)) {
            val r = call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to bad)
            assertEquals("BAD_ARGUMENT", r["error"])
        }
    }

    @Test fun slowBrainTimesOutAsNone() {
        BrainUiBridge.port = FakePort(
            suggestion = SuggestionView(mapOf("colorMode" to "MONO"), "history"),
            suggestDelayMs = BrainUiBridge.SUGGEST_BUDGET_MS + 1_000,
        )
        val r = call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1")
        assertEquals(false, r["ok"])
        assertEquals("NONE", r["error"])
    }

    @Test fun throwingBrainNeverLeaksItsMessage() {
        BrainUiBridge.port = FakePort(throwOnSuggest = true)
        val r = call(BrainUiBridge.METHOD_SUGGEST_SETTINGS, "printerId" to "p1")
        assertEquals(mapOf<String, Any?>("ok" to false, "error" to "FAILED"), r)
    }

    @Test fun faultKeysMustLookLikeKeys() {
        BrainUiBridge.port = FakePort(fault = FaultView("PAPER_JAMMED", listOf("CLEAR_JAM", "free text here", "REFILL_PAPER")))
        val r = call(BrainUiBridge.METHOD_EXPLAIN_FAULT, "printerId" to "p1")
        assertEquals("PAPER_JAMMED", r["faultKey"])
        assertEquals(listOf("CLEAR_JAM", "REFILL_PAPER"), r["actionKeys"])
        BrainUiBridge.port = FakePort(fault = FaultView("some long sentence the model wrote", emptyList()))
        assertEquals(false, call(BrainUiBridge.METHOD_EXPLAIN_FAULT, "printerId" to "p1")["ok"])
    }

    @Test fun savedListIsCappedAndKindsNormalised() {
        val items = (1..600).map { SavedItemView("id$it", if (it == 1) "weird" else "term", "x".repeat(500), 1L) }
        BrainUiBridge.port = FakePort(saved = SavedListView(items, 42))
        val r = call(BrainUiBridge.METHOD_LIST_SAVED)
        @Suppress("UNCHECKED_CAST")
        val out = r["items"] as List<Map<String, Any?>>
        assertEquals(BrainUiBridge.MAX_ITEMS, out.size)
        assertEquals("choice", out[0]["kind"])
        assertEquals(BrainUiBridge.MAX_LABEL_CHARS, (out[0]["label"] as String).length)
        assertEquals(42L, r["totalBytes"])
    }

    @Test fun deleteAndResetReachThePort() {
        val port = FakePort()
        BrainUiBridge.port = port
        assertEquals(true, call(BrainUiBridge.METHOD_DELETE_SAVED, "id" to "a1")["ok"])
        assertEquals(listOf("a1"), port.deleted)
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_DELETE_SAVED, "id" to "../x")["error"])
        assertEquals(true, call(BrainUiBridge.METHOD_RESET_SAVED)["ok"])
        assertEquals(1, port.resets)
    }

    @Test fun optionsKeepOnlyKnownFamiliesStatesAndKeys() {
        BrainUiBridge.port = FakePort(
            options = OptionsGuideView(
                families = listOf(
                    OptionsFamilyView(
                        "paperSize",
                        listOf(
                            OptionsEntryView("A4", "unchanged", "A4"),
                            OptionsEntryView("letter", "unchanged", "letter"),
                            OptionsEntryView("LEGAL", "whatever", "LEGAL"),
                            OptionsEntryView("A5", "notListed", "not a key"),
                        ),
                    ),
                    OptionsFamilyView("paperWeight", listOf(OptionsEntryView("A4", "unchanged", "A4"))),
                ),
                finishing = listOf("staple", "glue"),
            ),
        )
        val r = call(BrainUiBridge.METHOD_EXPLAIN_OPTIONS, "printerId" to "p1")
        assertEquals(true, r["ok"])
        @Suppress("UNCHECKED_CAST")
        val families = r["families"] as List<Map<String, Any?>>
        assertEquals(1, families.size)
        assertEquals("paperSize", families[0]["key"])
        @Suppress("UNCHECKED_CAST")
        val entries = families[0]["entries"] as List<Map<String, Any?>>
        assertEquals(listOf("A4", "A5"), entries.map { it["value"] })
        // A sentAs that is not a plain key falls back to the value itself, never to free text.
        assertEquals("A5", entries[1]["sentAs"])
        assertEquals(listOf("staple"), r["finishing"])
    }

    @Test fun optionsNeedAPrinterIdAndSomethingToSay() {
        BrainUiBridge.port = FakePort(options = OptionsGuideView(emptyList(), emptyList()))
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_EXPLAIN_OPTIONS)["error"])
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_EXPLAIN_OPTIONS, "printerId" to "../x")["error"])
        assertEquals("NONE", call(BrainUiBridge.METHOD_EXPLAIN_OPTIONS, "printerId" to "p1")["error"])
    }

    @Test fun optionsAreUnavailableWithoutAPort() {
        assertEquals("UNAVAILABLE", call(BrainUiBridge.METHOD_EXPLAIN_OPTIONS, "printerId" to "p1")["error"])
    }

    private fun statusView(
        headline: String = "ready",
        online: String = "ONLINE",
        paper: String = "READY",
        toner: String = "OK",
        error: String = "NONE",
    ) = StatusSummaryView(
        headline,
        listOf(
            StatusLineView("online", online),
            StatusLineView("paper", paper),
            StatusLineView("toner", toner),
            StatusLineView("error", error),
        ),
    )

    @Test fun statusAnswersWithItsFourReadingsInOrder() {
        BrainUiBridge.port = FakePort(
            status = statusView(headline = "paperJammed", paper = "JAMMED"),
        )
        val r = call(BrainUiBridge.METHOD_EXPLAIN_STATUS, "printerId" to "p1")
        assertEquals(true, r["ok"])
        assertEquals("paperJammed", r["headline"])
        @Suppress("UNCHECKED_CAST")
        val lines = r["lines"] as List<Map<String, Any?>>
        assertEquals(listOf("online", "paper", "toner", "error"), lines.map { it["key"] })
        assertEquals("JAMMED", lines[1]["state"])
    }

    /** A reading nobody gave is its own answer, and it reaches the app as such. */
    @Test fun statusKeepsNotReportedAsAnAnswer() {
        BrainUiBridge.port = FakePort(status = statusView(headline = "partlyReported", toner = "NOT_REPORTED"))
        val r = call(BrainUiBridge.METHOD_EXPLAIN_STATUS, "printerId" to "p1")
        @Suppress("UNCHECKED_CAST")
        val lines = r["lines"] as List<Map<String, Any?>>
        assertEquals("NOT_REPORTED", lines[2]["state"])
        assertEquals("partlyReported", r["headline"])
    }

    @Test fun statusRefusesAStateThatBelongsToAnotherReading() {
        BrainUiBridge.port = FakePort(status = statusView(paper = "OK"))
        assertEquals("NONE", call(BrainUiBridge.METHOD_EXPLAIN_STATUS, "printerId" to "p1")["error"])
        BrainUiBridge.port = FakePort(status = statusView(headline = "everythingIsFine"))
        assertEquals("NONE", call(BrainUiBridge.METHOD_EXPLAIN_STATUS, "printerId" to "p1")["error"])
    }

    /** A status missing a reading would read as "the printer did not say"; it shows nothing instead. */
    @Test fun statusRefusesAPartialOrRepeatedReading() {
        BrainUiBridge.port = FakePort(
            status = StatusSummaryView(
                "ready",
                listOf(StatusLineView("online", "ONLINE"), StatusLineView("paper", "READY")),
            ),
        )
        assertEquals("NONE", call(BrainUiBridge.METHOD_EXPLAIN_STATUS, "printerId" to "p1")["error"])
        BrainUiBridge.port = FakePort(
            status = StatusSummaryView(
                "ready",
                listOf(
                    StatusLineView("online", "ONLINE"),
                    StatusLineView("online", "ONLINE"),
                    StatusLineView("toner", "OK"),
                    StatusLineView("error", "NONE"),
                ),
            ),
        )
        assertEquals("NONE", call(BrainUiBridge.METHOD_EXPLAIN_STATUS, "printerId" to "p1")["error"])
    }

    @Test fun statusNeedsAPrinterIdAndSomethingToSay() {
        BrainUiBridge.port = FakePort(status = statusView())
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_EXPLAIN_STATUS)["error"])
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_EXPLAIN_STATUS, "printerId" to "../x")["error"])
        BrainUiBridge.port = FakePort()
        assertEquals("NONE", call(BrainUiBridge.METHOD_EXPLAIN_STATUS, "printerId" to "p1")["error"])
    }

    @Test fun statusIsUnavailableWithoutAPort() {
        assertEquals("UNAVAILABLE", call(BrainUiBridge.METHOD_EXPLAIN_STATUS, "printerId" to "p1")["error"])
    }

    private fun check(status: String, fault: String = "none", source: String = "live") =
        mapOf("status" to status, "fault" to fault, "source" to source)

    @Test fun diagnosticsAnswersWithWhatTheRunMeans() {
        BrainUiBridge.port = FakePort()
        val r = call(
            BrainUiBridge.METHOD_EXPLAIN_DIAGNOSTICS,
            "tests" to listOf(
                check("critical", "network_unreachable"),
                check("critical", "network_unreachable"),
                check("healthy"),
                check("unknown", "not_determined", "stored"),
            ),
        )
        assertEquals(true, r["ok"])
        assertEquals("networkUnreachable", r["headline"])
        assertEquals(4, r["total"])
        assertEquals(2, r["failed"])
        assertEquals(1, r["unknown"])
        assertEquals(false, r["stale"])
        @Suppress("UNCHECKED_CAST")
        val causes = r["causes"] as List<Map<String, Any?>>
        assertEquals("network_unreachable", causes[0]["fault"])
        assertEquals(2, causes[0]["count"])
    }

    @Test fun diagnosticsFromTheLastDiscoverySaySo() {
        BrainUiBridge.port = FakePort()
        val r = call(
            BrainUiBridge.METHOD_EXPLAIN_DIAGNOSTICS,
            "tests" to listOf(check("healthy", "none", "stored"), check("healthy", "none", "stored")),
        )
        assertEquals(true, r["stale"])
        assertEquals("ready", r["headline"])
    }

    /** A check the app could not classify is dropped, never guessed into a status. */
    @Test fun diagnosticsDropUnclassifiableChecks() {
        BrainUiBridge.port = FakePort()
        val r = call(
            BrainUiBridge.METHOD_EXPLAIN_DIAGNOSTICS,
            "tests" to listOf(
                check("broken"),
                check("critical", "because the printer said so"),
                check("critical", "port_closed", "maybe"),
                check("healthy"),
            ),
        )
        assertEquals(true, r["ok"])
        assertEquals(1, r["total"])
        assertEquals("ready", r["headline"])
    }

    @Test fun diagnosticsNeedSomethingToRead() {
        BrainUiBridge.port = FakePort()
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_EXPLAIN_DIAGNOSTICS)["error"])
        assertEquals("BAD_ARGUMENT", call(BrainUiBridge.METHOD_EXPLAIN_DIAGNOSTICS, "tests" to "seven")["error"])
        assertEquals("NONE", call(BrainUiBridge.METHOD_EXPLAIN_DIAGNOSTICS, "tests" to emptyList<Any>())["error"])
        assertEquals(
            "NONE",
            call(BrainUiBridge.METHOD_EXPLAIN_DIAGNOSTICS, "tests" to listOf(check("broken")))["error"]
        )
    }

    @Test fun methodSetDoesNotCoverConsentOrPrinting() {
        assertFalse("getCloudConsentStatus" in BrainUiBridge.METHODS)
        assertFalse("grantCloudConsent" in BrainUiBridge.METHODS)
        assertTrue(BrainUiBridge.METHODS.none { it.contains("print", ignoreCase = true) || it.contains("submit", ignoreCase = true) })
    }
}
