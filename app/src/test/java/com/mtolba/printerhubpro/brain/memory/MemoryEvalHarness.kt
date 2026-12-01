package com.mtolba.printerhubpro.brain.memory

import kotlin.math.max

/** One graded eval item. [group] is e.g. "egyptian", "msa", "english". [input] and [expected] are opaque strings. */
data class EvalItem(val id: String, val group: String, val input: String, val expected: String)

data class ArmItemResult(val id: String, val group: String, val correct: Boolean, val latencyMs: Long)

data class ArmReport(
    val name: String,
    val n: Int,
    val accuracy: Double,
    val byGroup: Map<String, Double>,
    val p95Ms: Long,
    val results: List<ArmItemResult>
)

/**
 * Evaluation protocol helper (spec: A alone, B + glossary/priors/cache, C + retrieval).
 * The solver is injected, so the same code scores any arm with the model, with a fake, or with rules only.
 * Learning must be shown on items the memory has NOT seen: use [splitByFold] so that the examples fed to
 * the memory never contain the item being scored.
 */
object MemoryEvalHarness {

    fun run(name: String, items: List<EvalItem>, solve: (EvalItem) -> Pair<String?, Long>): ArmReport {
        val res = items.map { i ->
            val (out, ms) = solve(i)
            ArmItemResult(i.id, i.group, out != null && out.trim() == i.expected.trim(), ms)
        }
        val acc = if (res.isEmpty()) 0.0 else res.count { it.correct }.toDouble() / res.size
        val groups = res.groupBy { it.group }.mapValues { (_, v) -> v.count { it.correct }.toDouble() / v.size }
        return ArmReport(name, res.size, acc, groups, percentile(res.map { it.latencyMs }, 0.95), res)
    }

    fun percentile(values: List<Long>, p: Double): Long {
        if (values.isEmpty()) return 0
        val s = values.sorted()
        return s[max(0, kotlin.math.ceil(p * s.size).toInt() - 1)]
    }

    /** k-fold split by index; items of fold f are scored, all other folds may be written to memory. */
    fun splitByFold(items: List<EvalItem>, folds: Int, fold: Int): Pair<List<EvalItem>, List<EvalItem>> {
        require(fold in 0 until folds)
        val test = items.filterIndexed { i, _ -> i % folds == fold }
        val train = items.filterIndexed { i, _ -> i % folds != fold }
        return train to test
    }

    /**
     * Exact two-sided McNemar test on paired per-item correctness of two arms over the same items.
     * Returns (onlyBCorrect, onlyACorrect, pValue). Small p means the arms really differ.
     */
    fun mcnemar(a: ArmReport, b: ArmReport): Triple<Int, Int, Double> {
        val bm = b.results.associateBy { it.id }
        var onlyB = 0; var onlyA = 0
        for (r in a.results) {
            val o = bm[r.id] ?: continue
            if (o.correct && !r.correct) onlyB++ else if (r.correct && !o.correct) onlyA++
        }
        val n = onlyA + onlyB
        if (n == 0) return Triple(onlyB, onlyA, 1.0)
        val k = minOf(onlyA, onlyB)
        var tail = 0.0
        for (i in 0..k) tail += binom(n, i) / Math.pow(2.0, n.toDouble())
        return Triple(onlyB, onlyA, minOf(1.0, 2 * tail))
    }

    private fun binom(n: Int, k: Int): Double {
        var r = 1.0
        for (i in 1..k) r = r * (n - k + i) / i
        return r
    }

    /** Gate check from the design: overall, Egyptian, lift over rules-only (points), p95. */
    fun gates(model: ArmReport, rules: ArmReport, egyptianGroup: String = "egyptian"): Map<String, Boolean> = mapOf(
        "overall>=0.85" to (model.accuracy >= 0.85),
        "egyptian>=0.80" to ((model.byGroup[egyptianGroup] ?: 0.0) >= 0.80),
        "beatsRulesBy10pts" to (model.accuracy - rules.accuracy >= 0.10),
        "p95<=4000ms" to (model.p95Ms <= 4000)
    )
}
