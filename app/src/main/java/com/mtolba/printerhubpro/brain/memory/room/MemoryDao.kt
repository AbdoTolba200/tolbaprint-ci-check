package com.mtolba.printerhubpro.brain.memory.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface MemoryDao {
    // ---- mem_example
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExample(row: MemExampleEntity)

    @Query("SELECT * FROM mem_example WHERE id = :id LIMIT 1")
    suspend fun getExample(id: String): MemExampleEntity?

    @Query("SELECT * FROM mem_example WHERE task = :task AND inputHash = :inputHash LIMIT 1")
    suspend fun findExample(task: String, inputHash: String): MemExampleEntity?

    @Query("SELECT * FROM mem_example WHERE task = :task AND embedderId = :embedderId")
    suspend fun examplesForTask(task: String, embedderId: String): List<MemExampleEntity>

    @Query("SELECT * FROM mem_example ORDER BY createdAt DESC LIMIT :limit OFFSET :offset")
    suspend fun listExamples(limit: Int, offset: Int): List<MemExampleEntity>

    @Query("UPDATE mem_example SET quality = :quality, acceptCount = :acceptCount, rejectCount = :rejectCount, lastUsedAt = :lastUsedAt WHERE id = :id")
    suspend fun updateExampleFeedback(id: String, quality: Float, acceptCount: Int, rejectCount: Int, lastUsedAt: Long)

    @Query("UPDATE mem_example SET lastUsedAt = :now, useCount = useCount + 1 WHERE id IN (:ids)")
    suspend fun touchExamples(ids: List<String>, now: Long)

    @Query("SELECT id, quality, createdAt, lastUsedAt, useCount FROM mem_example")
    suspend fun exampleMetas(): List<ExampleMetaRow>

    @Query("DELETE FROM mem_example WHERE id IN (:ids)")
    suspend fun deleteExamples(ids: List<String>): Int

    @Query("SELECT COUNT(*) FROM mem_example")
    suspend fun countExamples(): Int

    @Query("SELECT COALESCE(SUM((LENGTH(inputText) + LENGTH(outputJson)) * 2 + LENGTH(embedding) + 160), 0) FROM mem_example")
    suspend fun exampleBytes(): Long

    // ---- glossary
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGlossary(row: GlossaryEntity)

    @Query("SELECT * FROM glossary")
    suspend fun allGlossary(): List<GlossaryEntity>

    @Query("SELECT * FROM glossary ORDER BY updatedAt DESC LIMIT :limit OFFSET :offset")
    suspend fun listGlossary(limit: Int, offset: Int): List<GlossaryEntity>

    @Query("SELECT hits FROM glossary WHERE id = :id")
    suspend fun glossaryHits(id: String): Int?

    @Query("UPDATE glossary SET hits = hits + 1 WHERE id IN (:ids)")
    suspend fun bumpGlossaryHits(ids: List<String>)

    @Query("DELETE FROM glossary WHERE id = :id")
    suspend fun deleteGlossary(id: String): Int

    @Query("DELETE FROM glossary WHERE id IN (SELECT id FROM glossary ORDER BY hits ASC, updatedAt ASC LIMIT MAX(0, (SELECT COUNT(*) FROM glossary) - :keep))")
    suspend fun trimGlossary(keep: Int): Int

    @Query("SELECT COUNT(*) FROM glossary")
    suspend fun countGlossary(): Int

    @Query("SELECT COALESCE(SUM((LENGTH(term) + LENGTH(canonical)) * 2 + 100), 0) FROM glossary")
    suspend fun glossaryBytes(): Long

    // ---- pref_prior
    @Query("UPDATE pref_prior SET count = count + 1, updatedAt = :now WHERE scope = :scope AND prefKey = :prefKey AND prefValue = :prefValue")
    suspend fun incrementPref(scope: String, prefKey: String, prefValue: String, now: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPref(row: PrefPriorEntity)

    @Query("SELECT * FROM pref_prior WHERE scope = :scope AND prefKey = :prefKey")
    suspend fun prefRows(scope: String, prefKey: String): List<PrefPriorEntity>

    @Query("DELETE FROM pref_prior WHERE scope = :scope AND prefKey = :prefKey")
    suspend fun deletePrefGroup(scope: String, prefKey: String): Int

    @Query("SELECT * FROM pref_prior ORDER BY updatedAt DESC LIMIT :limit OFFSET :offset")
    suspend fun listPrefs(limit: Int, offset: Int): List<PrefPriorEntity>

    @Query("DELETE FROM pref_prior WHERE rowid IN (SELECT rowid FROM pref_prior ORDER BY updatedAt ASC LIMIT MAX(0, (SELECT COUNT(*) FROM pref_prior) - :keep))")
    suspend fun trimPrefs(keep: Int): Int

    @Query("SELECT COUNT(*) FROM pref_prior")
    suspend fun countPrefs(): Int

    // ---- cache
    @Query("SELECT * FROM cache WHERE cacheKey = :key LIMIT 1")
    suspend fun getCache(key: String): CacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCache(row: CacheEntity)

    @Query("UPDATE cache SET hits = hits + 1 WHERE cacheKey = :key")
    suspend fun bumpCacheHit(key: String)

    @Query("DELETE FROM cache WHERE expiresAt <= :now")
    suspend fun deleteExpiredCache(now: Long): Int

    @Query("DELETE FROM cache WHERE cacheKey IN (SELECT cacheKey FROM cache ORDER BY createdAt ASC LIMIT MAX(0, (SELECT COUNT(*) FROM cache) - :keep))")
    suspend fun trimCache(keep: Int): Int

    @Query("SELECT COUNT(*) FROM cache")
    suspend fun countCache(): Int

    @Query("SELECT COALESCE(SUM(LENGTH(valueJson) * 2 + 100), 0) FROM cache")
    suspend fun cacheBytes(): Long

    // ---- past_print
    @Insert
    suspend fun insertPastPrint(row: PastPrintEntity): Long

    @Query("SELECT * FROM past_print WHERE (:printerId IS NULL OR printerId = :printerId) ORDER BY id DESC LIMIT :limit")
    suspend fun recentPastPrints(printerId: String?, limit: Int): List<PastPrintEntity>

    @Query("SELECT * FROM past_print ORDER BY id DESC LIMIT :limit OFFSET :offset")
    suspend fun listPastPrints(limit: Int, offset: Int): List<PastPrintEntity>

    @Query("DELETE FROM past_print WHERE id = :id")
    suspend fun deletePastPrint(id: Long): Int

    @Query("DELETE FROM past_print WHERE id IN (SELECT id FROM past_print ORDER BY id ASC LIMIT MAX(0, (SELECT COUNT(*) FROM past_print) - :keep))")
    suspend fun trimPastPrints(keep: Int): Int

    @Query("SELECT COUNT(*) FROM past_print")
    suspend fun countPastPrints(): Int

    // ---- audit
    @Insert
    suspend fun addAudit(row: AuditEntity): Long

    @Query("SELECT * FROM audit ORDER BY id DESC LIMIT :limit OFFSET :offset")
    suspend fun listAudit(limit: Int, offset: Int): List<AuditEntity>

    @Query("DELETE FROM audit WHERE id IN (SELECT id FROM audit ORDER BY id ASC LIMIT MAX(0, (SELECT COUNT(*) FROM audit) - :keep))")
    suspend fun trimAudit(keep: Int): Int

    @Query("SELECT COUNT(*) FROM audit")
    suspend fun countAudit(): Int

    // ---- reset
    @Query("DELETE FROM mem_example") suspend fun clearExamples()
    @Query("DELETE FROM glossary") suspend fun clearGlossary()
    @Query("DELETE FROM pref_prior") suspend fun clearPrefs()
    @Query("DELETE FROM cache") suspend fun clearCache()
    @Query("DELETE FROM audit") suspend fun clearAudit()
    @Query("DELETE FROM past_print") suspend fun clearPastPrints()
}

/** Projection for [MemoryDao.exampleMetas]. */
data class ExampleMetaRow(
    val id: String,
    val quality: Float,
    val createdAt: Long,
    val lastUsedAt: Long,
    val useCount: Int
)
