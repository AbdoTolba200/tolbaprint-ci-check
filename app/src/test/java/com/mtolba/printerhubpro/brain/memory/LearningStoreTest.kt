package com.mtolba.printerhubpro.brain.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearningStoreTest {
    private var clock = 1_000_000L
    private val ok = AcceptanceEvidence(validatorsPassed = true, userAccepted = true)

    private fun store(repo: MemoryRepository = FakeMemoryRepository(), policy: MemoryPolicy = MemoryPolicy()) =
        LearningStore(repo, HashedNgramEmbedder(), PiiCleaner(), policy) { clock++ }

    private fun rec(s: LearningStore, input: String, out: String, src: ExampleSource = ExampleSource.LOCAL_ACCEPTED, ev: AcceptanceEvidence = ok) =
        runBlocking { s.recordAccepted("suggest", input, out, src, ev) }

    @Test fun nothingStoredWithoutValidatorsAndUserAcceptance() {
        val repo = FakeMemoryRepository(); val s = store(repo)
        assertEquals(RecordOutcome.Refused(RefuseReason.NOT_VALIDATED), rec(s, "a4 duplex", "{\"d\":1}", ev = AcceptanceEvidence(false, true)))
        assertEquals(RecordOutcome.Refused(RefuseReason.NOT_ACCEPTED), rec(s, "a4 duplex", "{\"d\":1}", ev = AcceptanceEvidence(true, false)))
        assertEquals(0, repo.examples.size)
        assertEquals(2, repo.audit.count { it.event == "REFUSED" })
    }

    @Test fun piiRefusalBlocksStorage() {
        val repo = FakeMemoryRepository(); val s = store(repo)
        assertTrue(rec(s, "password: abc123", "{}") is RecordOutcome.Refused)
        assertEquals(0, repo.examples.size)
    }

    @Test fun storedInputIsCleanedAndAuditHasNoText() {
        val repo = FakeMemoryRepository(); val s = store(repo)
        val r = rec(s, "send a.b@mail.com the A4 copy", "{\"copies\":1}")
        assertTrue(r is RecordOutcome.Stored)
        val row = repo.examples.values.single()
        assertFalse(row.inputText.contains("mail.com"))
        assertTrue(repo.audit.none { it.task.contains("mail") || it.code.contains("A4") })
    }

    @Test fun outputWithFreeTextPiiIsRefused() {
        val repo = FakeMemoryRepository(); val s = store(repo)
        val r = rec(s, "scan name", "{\"name\":\"x\",\"mail\":\"a@b.co\"}")
        assertEquals(RecordOutcome.Refused(RefuseReason.CONTAINS_PLACEHOLDER_IN_OUTPUT), r)
    }

    @Test fun sameAnswerAcceptedAgainRaisesQualityOnceRow() {
        val repo = FakeMemoryRepository(); val s = store(repo)
        rec(s, "print poster A3", "{\"p\":\"A3\"}")
        val q0 = repo.examples.values.single().quality
        rec(s, "print poster A3", "{\"p\":\"A3\"}")
        assertEquals(1, repo.examples.size)
        assertTrue(repo.examples.values.single().quality > q0)
    }

    @Test fun differentAnswerForSameInputReplacesOld() {
        val repo = FakeMemoryRepository(); val s = store(repo)
        rec(s, "print poster A3", "{\"p\":\"A3\"}")
        rec(s, "print poster A3", "{\"p\":\"A4\"}", ExampleSource.USER_CORRECTED)
        assertEquals("{\"p\":\"A4\"}", repo.examples.values.single().outputJson)
    }

    @Test fun repeatedRejectionDropsExample() = runBlocking {
        val repo = FakeMemoryRepository(); val s = store(repo)
        rec(s, "print poster A3", "{\"p\":\"A3\"}", ExampleSource.LOCAL_ACCEPTED) // 0.65
        val id = repo.examples.keys.single()
        s.recordFeedback(id, false) // 0.40
        assertEquals(1, repo.examples.size)
        s.recordFeedback(id, false) // 0.15 -> not below 0.15 yet
        s.recordFeedback(id, false) // 0.0 -> dropped
        assertEquals(0, repo.examples.size)
    }

    @Test fun retrievalFindsDialectParaphraseAndHonoursK() = runBlocking {
        val repo = FakeMemoryRepository(); val s = store(repo)
        rec(s, "\u0627\u0637\u0628\u0639 \u0646\u0633\u062E\u062A\u064A\u0646 \u0648\u0634 \u0648\u0648\u0634 \u0639\u0644\u0649 A4", "{\"duplex\":\"long\",\"copies\":2}")
        rec(s, "\u0627\u0644\u0637\u0627\u0628\u0639\u0629 \u0645\u0634 \u0634\u063A\u0627\u0644\u0629 \u0627\u0644\u0648\u0627\u064A \u0641\u0627\u064A \u0642\u0627\u0637\u0639", "{\"fault\":\"wifi\"}")
        rec(s, "print photo 10x15 glossy", "{\"paper\":\"photo\"}")
        val hits = s.retrieve("suggest", "\u0627\u0637\u0628\u0639 \u0646\u0633\u062E\u062A\u064A\u0646 \u0648\u0634 \u0648\u0648\u0634 \u0639\u0644\u0649 A4 \u0645\u0646 \u0641\u0636\u0644\u0643", 9)
        assertTrue(hits.isNotEmpty())
        assertEquals("{\"duplex\":\"long\",\"copies\":2}", hits.first().row.outputJson)
        assertTrue(hits.size <= 4)
        assertTrue(s.retrieve("other_task", "print photo 10x15 glossy").isEmpty())
        assertTrue(s.retrieve("suggest", "password: zzz").isEmpty())
        assertEquals(1, repo.examples.values.first { it.outputJson.contains("duplex") }.useCount)
    }

    @Test fun exampleCapEvictsLowestKeepScoreFirst() {
        val repo = FakeMemoryRepository()
        val s = store(repo, MemoryPolicy(maxExamples = 10, evictBatch = 3))
        rec(s, "special corrected input one", "{\"a\":0}", ExampleSource.USER_CORRECTED)
        for (i in 1..14) rec(s, "plain input number $i copies", "{\"a\":$i}", ExampleSource.RULES_ACCEPTED)
        assertTrue(repo.examples.size <= 10)
        assertTrue(repo.examples.values.any { it.source == "USER_CORRECTED" })
        assertTrue(repo.audit.any { it.event == "EVICTED" })
    }

    @Test fun byteCapEvictsCacheBeforeExamples() = runBlocking {
        val repo = FakeMemoryRepository()
        val s = store(repo, MemoryPolicy(maxTotalBytes = 6_000, evictBatch = 2))
        rec(s, "first input here", "{\"a\":1}")
        for (i in 1..30) s.cachePut("k$i", "suggest", "{\"v\":$i}", ExampleSource.LOCAL_ACCEPTED, ok)
        assertTrue(repo.stats().approxBytes <= 6_000)
        assertEquals(1, repo.examples.size)
    }

    @Test fun cacheRulesAndExpiry() = runBlocking {
        val repo = FakeMemoryRepository(); val s = store(repo, MemoryPolicy(cacheTtlMs = 1000))
        assertFalse(s.cachePut("k", "t", "{}", ExampleSource.CLOUD_ACCEPTED, AcceptanceEvidence(true, false)))
        assertFalse(s.cachePut("k", "t", "{}", ExampleSource.LOCAL_ACCEPTED, AcceptanceEvidence(false, true)))
        assertTrue(s.cachePut("k", "t", "{\"x\":1}", ExampleSource.LOCAL_ACCEPTED, AcceptanceEvidence(true, false)))
        assertEquals("{\"x\":1}", s.cacheGet("k"))
        clock += 5000
        assertNull(s.cacheGet("k"))
        assertNotEquals(s.cacheKey("t", "a b", 1, "m"), s.cacheKey("t", "a b", 2, "m"))
    }

    private fun assertNotEquals(a: Any, b: Any) = assertTrue(a != b)

    @Test fun glossaryLearnsMatchesWholeWordsAndRefusesPii() = runBlocking {
        val repo = FakeMemoryRepository(); val s = store(repo)
        assertTrue(s.learnGlossary("\u0648\u0634 \u0648\u0627\u062D\u062F", "simplex", ExampleSource.USER_CORRECTED, ok) is RecordOutcome.Stored)
        assertTrue(s.learnGlossary("0101234567 8", "x", ExampleSource.USER_CORRECTED, ok) is RecordOutcome.Refused)
        assertTrue(s.learnGlossary("a@b.co", "x", ExampleSource.USER_CORRECTED, ok) is RecordOutcome.Refused)
        val hits = s.glossaryMatches("\u0627\u0637\u0628\u0639 \u0648\u0634 \u0648\u0627\u062D\u062F \u0645\u0646 \u0641\u0636\u0644\u0643")
        assertEquals("simplex", hits.single().canonical)
        assertTrue(s.glossaryMatches("\u0648\u0634\u0648\u0627\u062D\u062F").isEmpty())
    }

    @Test fun prefPriorNeedsSamplesThenReportsSmoothedConfidenceAndDecays() = runBlocking {
        val repo = FakeMemoryRepository(); val s = store(repo)
        s.observePref("printer1", "duplex", "long_edge"); s.observePref("printer1", "duplex", "long_edge")
        assertNull(s.topPrior("printer1", "duplex"))
        s.observePref("printer1", "duplex", "long_edge")
        val p = s.topPrior("printer1", "duplex")!!
        assertEquals("long_edge", p.value); assertEquals(0.8f, p.confidence, 1e-5f)
        s.observePref("printer1", "duplex", "none")
        assertEquals("long_edge", s.topPrior("printer1", "duplex")!!.value)
        repeat(70) { s.observePref("printer2", "color", "mono") }
        assertTrue(repo.prefs.filter { it.scope == "printer2" }.sumOf { it.count } <= 60)
        s.observePref("p", "bad key!", "v")
        assertTrue(repo.prefs.none { it.scope == "p" })
    }

    @Test fun deleteResetExportAndNoEmbeddingsLeak() = runBlocking {
        val repo = FakeMemoryRepository(); val s = store(repo)
        rec(s, "print poster A3 please", "{\"p\":\"A3\"}")
        s.observePref("pr", "duplex", "none")
        val json = s.exportJson()
        assertTrue(json.contains("tolbaprint-memory-v1"))
        assertTrue(json.contains("print poster A3 please"))
        assertFalse(json.contains("embedding"))
        val id = repo.examples.keys.single()
        assertTrue(s.delete(MemoryKind.EXAMPLE, id))
        assertFalse(s.delete(MemoryKind.EXAMPLE, id))
        assertTrue(s.delete(MemoryKind.PREF, "pr|duplex"))
        rec(s, "another input text", "{\"p\":1}")
        s.reset()
        assertEquals(0, repo.examples.size); assertEquals(0, repo.prefs.size)
        assertEquals(listOf("RESET"), repo.audit.map { it.event })
    }

    @Test fun printHistoryRecordsOnlySuccessfulSafePrintsAndFeedsPriors() = runBlocking {
        val repo = FakeMemoryRepository(); val s = store(repo, MemoryPolicy(maxPastPrints = 3))
        assertFalse(s.recordSuccessfulPrint("p1", "pdf", "a4", "mono", "long_edge", "normal", "auto", 1, submitSucceeded = false))
        assertFalse(s.recordSuccessfulPrint("p1", "my file.pdf", "a4", "mono", "none", "normal", "auto", 1, true))
        assertFalse(s.recordSuccessfulPrint("p1", "pdf", "a4", "mono", "none", "normal", "auto", 0, true))
        repeat(5) { assertTrue(s.recordSuccessfulPrint("p1", "pdf", "a4", "mono", "long_edge", "normal", "auto", 2, true)) }
        assertTrue(s.recordSuccessfulPrint("p2", "jpg", "photo", "color", "none", "best", "auto", 1, true))
        assertEquals(3, repo.prints.size)
        assertEquals("p2", s.recentPrints(null, 5).first().printerId)
        assertEquals(2, s.recentPrints("p1", 5).size)
        assertEquals("long_edge", s.topPrior("p1", "duplex")!!.value)
        assertEquals("2", s.topPrior("p1", "copies")!!.value)
        val hid = repo.prints.first().id
        assertTrue(s.delete(MemoryKind.HISTORY, hid.toString()))
    }

    @Test fun dataApiDispatch() = runBlocking {
        val repo = FakeMemoryRepository(); val s = store(repo); val api = MemoryDataApi(s)
        rec(s, "print poster A3 please", "{\"p\":\"A3\"}")
        assertTrue(api.handle("memoryStats", emptyMap()).contains("\"examples\":1"))
        assertTrue(api.handle("memoryList", mapOf("kind" to "example")).contains("print poster A3 please"))
        assertTrue(api.handle("memoryReset", emptyMap()).contains("confirm_required"))
        assertEquals(1, repo.examples.size)
        assertTrue(api.handle("memoryDelete", mapOf("kind" to "example", "id" to repo.examples.keys.single())).contains("\"deleted\":true"))
        assertTrue(api.handle("memoryReset", mapOf("confirm" to true)).contains("\"ok\":true"))
        assertTrue(api.handle("nope", emptyMap()).contains("unknown_method"))
        assertNotNull(api.handles("memoryExport"))
    }
}
