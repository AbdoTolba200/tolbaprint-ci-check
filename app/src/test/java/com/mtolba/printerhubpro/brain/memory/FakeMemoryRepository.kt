package com.mtolba.printerhubpro.brain.memory

/** In-memory [MemoryRepository] for JVM unit tests. Mirrors the Room adapter's semantics. */
class FakeMemoryRepository : MemoryRepository {
    val examples = LinkedHashMap<String, ExampleRow>()
    val glossary = LinkedHashMap<String, GlossaryRow>()
    val prefs = ArrayList<PrefRow>()
    val cache = LinkedHashMap<String, CacheRow>()
    val audit = ArrayList<AuditRow>()
    val prints = ArrayList<PastPrintRow>()
    private var printSeq = 0L
    private var auditSeq = 0L

    override suspend fun insertExample(row: ExampleRow) { examples[row.id] = row }
    override suspend fun getExample(id: String) = examples[id]
    override suspend fun findExample(task: String, inputHash: String) =
        examples.values.firstOrNull { it.task == task && it.inputHash == inputHash }
    override suspend fun examplesForTask(task: String, embedderId: String) =
        examples.values.filter { it.task == task && it.embedderId == embedderId }
    override suspend fun listExamples(limit: Int, offset: Int) =
        examples.values.sortedByDescending { it.createdAt }.drop(offset).take(limit)
    override suspend fun updateExampleFeedback(id: String, quality: Float, acceptCount: Int, rejectCount: Int, lastUsedAt: Long) {
        examples[id]?.let { examples[id] = it.copy(quality = quality, acceptCount = acceptCount, rejectCount = rejectCount, lastUsedAt = lastUsedAt) }
    }
    override suspend fun touchExamples(ids: List<String>, now: Long) {
        for (id in ids) examples[id]?.let { examples[id] = it.copy(lastUsedAt = now, useCount = it.useCount + 1) }
    }
    override suspend fun exampleMetas() = examples.values.map { ExampleMeta(it.id, it.quality, it.createdAt, it.lastUsedAt, it.useCount) }
    override suspend fun deleteExamples(ids: List<String>): Int = ids.count { examples.remove(it) != null }
    override suspend fun countExamples() = examples.size

    override suspend fun upsertGlossary(row: GlossaryRow) {
        val old = glossary[row.id]
        glossary[row.id] = if (old != null) row.copy(hits = old.hits) else row
    }
    override suspend fun allGlossary() = glossary.values.toList()
    override suspend fun listGlossary(limit: Int, offset: Int) = glossary.values.sortedByDescending { it.updatedAt }.drop(offset).take(limit)
    override suspend fun bumpGlossaryHits(ids: List<String>) { for (id in ids) glossary[id]?.let { glossary[id] = it.copy(hits = it.hits + 1) } }
    override suspend fun deleteGlossary(id: String): Int = if (glossary.remove(id) != null) 1 else 0
    override suspend fun trimGlossary(keep: Int): Int {
        val drop = glossary.values.sortedWith(compareBy({ it.hits }, { it.updatedAt })).take(maxOf(0, glossary.size - keep))
        drop.forEach { glossary.remove(it.id) }
        return drop.size
    }

    override suspend fun incrementPref(scope: String, prefKey: String, prefValue: String, now: Long) {
        val i = prefs.indexOfFirst { it.scope == scope && it.prefKey == prefKey && it.prefValue == prefValue }
        if (i >= 0) prefs[i] = prefs[i].copy(count = prefs[i].count + 1, updatedAt = now)
        else prefs.add(PrefRow(scope, prefKey, prefValue, 1, now))
    }
    override suspend fun prefRows(scope: String, prefKey: String) = prefs.filter { it.scope == scope && it.prefKey == prefKey }
    override suspend fun replacePrefGroup(scope: String, prefKey: String, rows: List<PrefRow>) {
        prefs.removeAll { it.scope == scope && it.prefKey == prefKey }; prefs.addAll(rows)
    }
    override suspend fun listPrefs(limit: Int, offset: Int) = prefs.sortedByDescending { it.updatedAt }.drop(offset).take(limit)
    override suspend fun deletePrefGroup(scope: String, prefKey: String): Int {
        val n = prefs.count { it.scope == scope && it.prefKey == prefKey }
        prefs.removeAll { it.scope == scope && it.prefKey == prefKey }
        return n
    }
    override suspend fun trimPrefs(keep: Int): Int {
        val drop = prefs.sortedBy { it.updatedAt }.take(maxOf(0, prefs.size - keep))
        prefs.removeAll(drop.toSet()); return drop.size
    }

    override suspend fun getCache(key: String) = cache[key]
    override suspend fun putCache(row: CacheRow) { cache[row.cacheKey] = row }
    override suspend fun bumpCacheHit(key: String) { cache[key]?.let { cache[key] = it.copy(hits = it.hits + 1) } }
    override suspend fun deleteExpiredCache(now: Long): Int {
        val d = cache.values.filter { it.expiresAt <= now }; d.forEach { cache.remove(it.cacheKey) }; return d.size
    }
    override suspend fun trimCache(keep: Int): Int {
        val d = cache.values.sortedBy { it.createdAt }.take(maxOf(0, cache.size - keep)); d.forEach { cache.remove(it.cacheKey) }; return d.size
    }
    override suspend fun countCache() = cache.size

    override suspend fun insertPastPrint(row: PastPrintRow) { prints.add(row.copy(id = ++printSeq)) }
    override suspend fun recentPastPrints(printerId: String?, limit: Int) =
        prints.filter { printerId == null || it.printerId == printerId }.sortedByDescending { it.id }.take(limit)
    override suspend fun listPastPrints(limit: Int, offset: Int) = prints.sortedByDescending { it.id }.drop(offset).take(limit)
    override suspend fun deletePastPrint(id: Long): Int { val n = prints.count { it.id == id }; prints.removeAll { it.id == id }; return n }
    override suspend fun trimPastPrints(keep: Int): Int { val n = maxOf(0, prints.size - keep); repeat(n) { prints.removeAt(0) }; return n }

    override suspend fun addAudit(ts: Long, event: String, task: String, code: String, n: Int) {
        audit.add(AuditRow(++auditSeq, ts, event, task, code, n))
    }
    override suspend fun listAudit(limit: Int, offset: Int) = audit.sortedByDescending { it.id }.drop(offset).take(limit)
    override suspend fun trimAudit(keep: Int): Int {
        val n = maxOf(0, audit.size - keep); repeat(n) { audit.removeAt(0) }; return n
    }

    override suspend fun stats(): MemoryStats {
        val bytes = examples.values.sumOf { it.approxBytes() } +
            cache.values.sumOf { (it.valueJson.length * 2 + 100).toLong() } +
            glossary.values.sumOf { ((it.term.length + it.canonical.length) * 2 + 100).toLong() }
        return MemoryStats(examples.size, glossary.size, prefs.size, cache.size, audit.size, prints.size, bytes)
    }

    override suspend fun resetAll() {
        examples.clear(); glossary.clear(); prefs.clear(); cache.clear(); audit.clear(); prints.clear()
    }
}
