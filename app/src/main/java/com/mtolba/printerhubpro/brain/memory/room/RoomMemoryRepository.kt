package com.mtolba.printerhubpro.brain.memory.room

import androidx.room.withTransaction
import com.mtolba.printerhubpro.brain.memory.AuditRow
import com.mtolba.printerhubpro.brain.memory.CacheRow
import com.mtolba.printerhubpro.brain.memory.ExampleMeta
import com.mtolba.printerhubpro.brain.memory.ExampleRow
import com.mtolba.printerhubpro.brain.memory.GlossaryRow
import com.mtolba.printerhubpro.brain.memory.MemoryRepository
import com.mtolba.printerhubpro.brain.memory.MemoryStats
import com.mtolba.printerhubpro.brain.memory.PastPrintRow
import com.mtolba.printerhubpro.brain.memory.PrefRow

/** Room adapter for [MemoryRepository]. Thin on purpose: all rules live in LearningStore (unit tested). */
class RoomMemoryRepository(private val db: BrainMemoryDatabase) : MemoryRepository {
    private val dao get() = db.memoryDao()

    override suspend fun insertExample(row: ExampleRow) = dao.insertExample(row.toEntity())
    override suspend fun getExample(id: String) = dao.getExample(id)?.toRow()
    override suspend fun findExample(task: String, inputHash: String) = dao.findExample(task, inputHash)?.toRow()
    override suspend fun examplesForTask(task: String, embedderId: String) = dao.examplesForTask(task, embedderId).map { it.toRow() }
    override suspend fun listExamples(limit: Int, offset: Int) = dao.listExamples(limit, offset).map { it.toRow() }
    override suspend fun updateExampleFeedback(id: String, quality: Float, acceptCount: Int, rejectCount: Int, lastUsedAt: Long) =
        dao.updateExampleFeedback(id, quality, acceptCount, rejectCount, lastUsedAt)
    override suspend fun touchExamples(ids: List<String>, now: Long) { if (ids.isNotEmpty()) dao.touchExamples(ids, now) }
    override suspend fun exampleMetas() = dao.exampleMetas().map { ExampleMeta(it.id, it.quality, it.createdAt, it.lastUsedAt, it.useCount) }
    override suspend fun deleteExamples(ids: List<String>): Int = if (ids.isEmpty()) 0 else dao.deleteExamples(ids)
    override suspend fun countExamples() = dao.countExamples()

    override suspend fun upsertGlossary(row: GlossaryRow) {
        val hits = dao.glossaryHits(row.id) ?: row.hits
        dao.upsertGlossary(GlossaryEntity(row.id, row.term, row.canonical, row.lang, row.source, hits, row.updatedAt))
    }
    override suspend fun allGlossary() = dao.allGlossary().map { GlossaryRow(it.id, it.term, it.canonical, it.lang, it.source, it.hits, it.updatedAt) }
    override suspend fun listGlossary(limit: Int, offset: Int) =
        dao.listGlossary(limit, offset).map { GlossaryRow(it.id, it.term, it.canonical, it.lang, it.source, it.hits, it.updatedAt) }
    override suspend fun bumpGlossaryHits(ids: List<String>) { if (ids.isNotEmpty()) dao.bumpGlossaryHits(ids) }
    override suspend fun deleteGlossary(id: String) = dao.deleteGlossary(id)
    override suspend fun trimGlossary(keep: Int) = dao.trimGlossary(keep)

    override suspend fun incrementPref(scope: String, prefKey: String, prefValue: String, now: Long) {
        db.withTransaction {
            if (dao.incrementPref(scope, prefKey, prefValue, now) == 0) {
                dao.insertPref(PrefPriorEntity(scope, prefKey, prefValue, 1, now))
            }
        }
    }
    override suspend fun prefRows(scope: String, prefKey: String) =
        dao.prefRows(scope, prefKey).map { PrefRow(it.scope, it.prefKey, it.prefValue, it.count, it.updatedAt) }
    override suspend fun replacePrefGroup(scope: String, prefKey: String, rows: List<PrefRow>) {
        db.withTransaction {
            dao.deletePrefGroup(scope, prefKey)
            rows.forEach { dao.insertPref(PrefPriorEntity(it.scope, it.prefKey, it.prefValue, it.count, it.updatedAt)) }
        }
    }
    override suspend fun listPrefs(limit: Int, offset: Int) =
        dao.listPrefs(limit, offset).map { PrefRow(it.scope, it.prefKey, it.prefValue, it.count, it.updatedAt) }
    override suspend fun deletePrefGroup(scope: String, prefKey: String) = dao.deletePrefGroup(scope, prefKey)
    override suspend fun trimPrefs(keep: Int) = dao.trimPrefs(keep)

    override suspend fun getCache(key: String) = dao.getCache(key)?.let { CacheRow(it.cacheKey, it.task, it.valueJson, it.createdAt, it.expiresAt, it.hits) }
    override suspend fun putCache(row: CacheRow) =
        dao.putCache(CacheEntity(row.cacheKey, row.task, row.valueJson, row.createdAt, row.expiresAt, row.hits))
    override suspend fun bumpCacheHit(key: String) = dao.bumpCacheHit(key)
    override suspend fun deleteExpiredCache(now: Long) = dao.deleteExpiredCache(now)
    override suspend fun trimCache(keep: Int) = dao.trimCache(keep)
    override suspend fun countCache() = dao.countCache()

    override suspend fun insertPastPrint(row: PastPrintRow) {
        dao.insertPastPrint(PastPrintEntity(0, row.printerId, row.fileKind, row.paper, row.color, row.duplex, row.quality, row.paperSource, row.copies, row.ts))
    }
    override suspend fun recentPastPrints(printerId: String?, limit: Int) = dao.recentPastPrints(printerId, limit).map { it.toRow() }
    override suspend fun listPastPrints(limit: Int, offset: Int) = dao.listPastPrints(limit, offset).map { it.toRow() }
    override suspend fun deletePastPrint(id: Long) = dao.deletePastPrint(id)
    override suspend fun trimPastPrints(keep: Int) = dao.trimPastPrints(keep)

    override suspend fun addAudit(ts: Long, event: String, task: String, code: String, n: Int) {
        dao.addAudit(AuditEntity(0, ts, event, task, code, n))
    }
    override suspend fun listAudit(limit: Int, offset: Int) =
        dao.listAudit(limit, offset).map { AuditRow(it.id, it.ts, it.event, it.task, it.code, it.n) }
    override suspend fun trimAudit(keep: Int) = dao.trimAudit(keep)

    override suspend fun stats() = MemoryStats(
        examples = dao.countExamples(),
        glossary = dao.countGlossary(),
        prefs = dao.countPrefs(),
        cache = dao.countCache(),
        audit = dao.countAudit(),
        pastPrints = dao.countPastPrints(),
        approxBytes = dao.exampleBytes() + dao.glossaryBytes() + dao.cacheBytes()
    )

    override suspend fun resetAll() {
        db.withTransaction {
            dao.clearExamples(); dao.clearGlossary(); dao.clearPrefs(); dao.clearCache(); dao.clearAudit(); dao.clearPastPrints()
        }
    }

    private fun PastPrintEntity.toRow() = PastPrintRow(id, printerId, fileKind, paper, color, duplex, quality, paperSource, copies, ts)

    private fun ExampleRow.toEntity() = MemExampleEntity(
        id, task, inputText, inputHash, outputJson, source, quality, createdAt, lastUsedAt,
        useCount, acceptCount, rejectCount, lang, embedderId, embedding
    )

    private fun MemExampleEntity.toRow() = ExampleRow(
        id, task, inputText, inputHash, outputJson, source, quality, createdAt, lastUsedAt,
        useCount, acceptCount, rejectCount, lang, embedderId, embedding
    )
}
