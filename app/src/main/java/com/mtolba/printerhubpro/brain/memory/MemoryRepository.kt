package com.mtolba.printerhubpro.brain.memory

/**
 * Storage port for the learning memory. The Room adapter implements it for production; tests use an
 * in-memory fake. All methods are suspend so Room can run them off the main thread.
 */
interface MemoryRepository {
    // examples
    suspend fun insertExample(row: ExampleRow)
    suspend fun getExample(id: String): ExampleRow?
    suspend fun findExample(task: String, inputHash: String): ExampleRow?
    suspend fun examplesForTask(task: String, embedderId: String): List<ExampleRow>
    suspend fun listExamples(limit: Int, offset: Int): List<ExampleRow>
    suspend fun updateExampleFeedback(id: String, quality: Float, acceptCount: Int, rejectCount: Int, lastUsedAt: Long)
    suspend fun touchExamples(ids: List<String>, now: Long)
    suspend fun exampleMetas(): List<ExampleMeta>
    suspend fun deleteExamples(ids: List<String>): Int
    suspend fun countExamples(): Int

    // glossary
    suspend fun upsertGlossary(row: GlossaryRow)
    suspend fun allGlossary(): List<GlossaryRow>
    suspend fun listGlossary(limit: Int, offset: Int): List<GlossaryRow>
    suspend fun bumpGlossaryHits(ids: List<String>)
    suspend fun deleteGlossary(id: String): Int
    suspend fun trimGlossary(keep: Int): Int

    // preference priors
    suspend fun incrementPref(scope: String, prefKey: String, prefValue: String, now: Long)
    suspend fun prefRows(scope: String, prefKey: String): List<PrefRow>
    suspend fun replacePrefGroup(scope: String, prefKey: String, rows: List<PrefRow>)
    suspend fun listPrefs(limit: Int, offset: Int): List<PrefRow>
    suspend fun deletePrefGroup(scope: String, prefKey: String): Int
    suspend fun trimPrefs(keep: Int): Int

    // cache
    suspend fun getCache(key: String): CacheRow?
    suspend fun putCache(row: CacheRow)
    suspend fun bumpCacheHit(key: String)
    suspend fun deleteExpiredCache(now: Long): Int
    suspend fun trimCache(keep: Int): Int
    suspend fun countCache(): Int

    // successful prints
    suspend fun insertPastPrint(row: PastPrintRow)
    suspend fun recentPastPrints(printerId: String?, limit: Int): List<PastPrintRow>
    suspend fun listPastPrints(limit: Int, offset: Int): List<PastPrintRow>
    suspend fun deletePastPrint(id: Long): Int
    suspend fun trimPastPrints(keep: Int): Int

    // audit (codes only)
    suspend fun addAudit(ts: Long, event: String, task: String, code: String, n: Int)
    suspend fun listAudit(limit: Int, offset: Int): List<AuditRow>
    suspend fun trimAudit(keep: Int): Int

    // sizes
    suspend fun stats(): MemoryStats

    /** Deletes every row of every learning table. */
    suspend fun resetAll()
}
