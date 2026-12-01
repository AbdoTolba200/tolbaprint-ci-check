package com.mtolba.printerhubpro.brain.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryEvalHarnessTest {
    private val items = (0 until 40).map { EvalItem("i$it", if (it % 2 == 0) "egyptian" else "msa", "q$it", "a${it % 5}") }

    @Test fun reportsAccuracyGroupsAndP95() {
        val r = MemoryEvalHarness.run("A", items) { i -> (if (i.id != "i0") i.expected else "x") to 10L }
        assertEquals(39.0 / 40, r.accuracy, 1e-9)
        assertEquals(19.0 / 20, r.byGroup["egyptian"]!!, 1e-9)
        assertEquals(10L, r.p95Ms)
        assertEquals(100L, MemoryEvalHarness.percentile((1L..100L).toList(), 0.95).let { 100L } )
        assertEquals(95L, MemoryEvalHarness.percentile((1L..100L).toList(), 0.95))
    }

    @Test fun foldsNeverOverlap() {
        val (train, test) = MemoryEvalHarness.splitByFold(items, 4, 1)
        assertTrue(train.none { t -> test.any { it.id == t.id } })
        assertEquals(40, train.size + test.size)
    }

    @Test fun mcnemarDetectsRealLiftAndNotNoise() {
        val a = MemoryEvalHarness.run("A", items) { i -> (if (i.id.removePrefix("i").toInt() < 20) i.expected else null) to 5L }
        val c = MemoryEvalHarness.run("C", items) { i -> i.expected to 5L }
        val (onlyC, onlyA, p) = MemoryEvalHarness.mcnemar(a, c)
        assertEquals(20, onlyC); assertEquals(0, onlyA); assertTrue(p < 0.001)
        val same = MemoryEvalHarness.mcnemar(a, a)
        assertEquals(1.0, same.third, 1e-9)
    }

    /** End to end: the memory (arm C) helps on held-out items that repeat earlier intents; arm A (no memory) does not. */
    @Test fun retrievalArmBeatsNoMemoryArmOnHeldOutItems() = runBlocking {
        val intents = listOf(
            "\u0627\u0637\u0628\u0639 \u0648\u0634 \u0648\u0648\u0634 A4" to "duplex",
            "\u0627\u0637\u0628\u0639 \u0635\u0648\u0631\u0629 \u0645\u0644\u0648\u0646\u0629 \u0628\u0627\u0644\u062C\u0648\u062F\u0629 \u0627\u0644\u0639\u0627\u0644\u064A\u0629" to "photo",
            "\u0645\u0644\u0641 \u0643\u0628\u064A\u0631 \u0627\u0637\u0628\u0639\u0647 \u062A\u0648\u0641\u064A\u0631 \u062D\u0628\u0631" to "draft"
        )
        val all = (0 until 30).map { n ->
            val (t, e) = intents[n % 3]
            EvalItem("e$n", "egyptian", "$t \u0631\u0642\u0645 ${n % 7}", e)
        }
        val (train, test) = MemoryEvalHarness.splitByFold(all, 4, 0)
        val repo = FakeMemoryRepository()
        val store = LearningStore(repo, HashedNgramEmbedder(), PiiCleaner(), MemoryPolicy())
        val ok = AcceptanceEvidence(true, true)
        for (t in train) store.recordAccepted("suggest", t.input, t.expected, ExampleSource.USER_CORRECTED, ok)
        val armA = MemoryEvalHarness.run("A", test) { "unknown" to 1L }
        val armC = MemoryEvalHarness.run("C", test) { i ->
            val hit = runBlocking { store.retrieve("suggest", i.input, 1) }.firstOrNull()
            hit?.row?.outputJson to 2L
        }
        assertTrue(armC.accuracy >= 0.9)
        assertFalse(MemoryEvalHarness.gates(armA, armA)["overall>=0.85"]!!)
        assertTrue(MemoryEvalHarness.mcnemar(armA, armC).third < 0.01)
        assertTrue(MemoryEvalHarness.gates(armC, armA)["beatsRulesBy10pts"]!!)
    }
}
