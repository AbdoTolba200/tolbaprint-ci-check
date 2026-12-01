package com.mtolba.printerhubpro.brain.memory

import kotlin.math.exp

/** Where an accepted answer came from. Drives its starting quality score. */
enum class ExampleSource(val startQuality: Float) {
    USER_CORRECTED(1.0f),
    CLOUD_ACCEPTED(0.8f),
    LOCAL_ACCEPTED(0.65f),
    RULES_ACCEPTED(0.5f)
}

/**
 * Proof that a candidate may be remembered. Both must be true: the answer passed the Kotlin validators
 * (PresetValidator, enforceCanonicalPayload, revalidatePrintDecision) AND the user accepted it.
 */
data class AcceptanceEvidence(val validatorsPassed: Boolean, val userAccepted: Boolean)

data class MemoryPolicy(
    val maxExamples: Int = 5_000,
    val maxTotalBytes: Long = 10L * 1024 * 1024,
    val maxGlossary: Int = 2_000,
    val maxPrefRows: Int = 2_000,
    val maxCache: Int = 500,
    val maxAudit: Int = 1_000,
    val maxPastPrints: Int = 500,
    val cacheTtlMs: Long = 7L * 24 * 3600 * 1000,
    val maxOutputChars: Int = 2_000,
    val minRetrievalCosine: Float = 0.55f,
    val maxK: Int = 4,
    val evictBatch: Int = 50,
    val prefMinSamples: Int = 3,
    val prefDecayAbove: Int = 60,
    val dropBelowQuality: Float = 0.15f
)

data class ExampleRow(
    val id: String,
    val task: String,
    val inputText: String,
    val inputHash: String,
    val outputJson: String,
    val source: String,
    val quality: Float,
    val createdAt: Long,
    val lastUsedAt: Long,
    val useCount: Int,
    val acceptCount: Int,
    val rejectCount: Int,
    val lang: String,
    val embedderId: String,
    val embedding: ByteArray
) {
    fun approxBytes(): Long = (inputText.length + outputJson.length) * 2L + embedding.size + 160L
}

data class ExampleMeta(
    val id: String,
    val quality: Float,
    val createdAt: Long,
    val lastUsedAt: Long,
    val useCount: Int
)

data class GlossaryRow(
    val id: String,
    val term: String,
    val canonical: String,
    val lang: String,
    val source: String,
    val hits: Int,
    val updatedAt: Long
)

/** One successful print, enums and ids only (no file names). Source of "based on your last prints". */
data class PastPrintRow(
    val id: Long,
    val printerId: String,
    val fileKind: String,
    val paper: String,
    val color: String,
    val duplex: String,
    val quality: String,
    val paperSource: String,
    val copies: Int,
    val ts: Long
)

data class PrefRow(val scope: String, val prefKey: String, val prefValue: String, val count: Int, val updatedAt: Long)

data class CacheRow(
    val cacheKey: String,
    val task: String,
    val valueJson: String,
    val createdAt: Long,
    val expiresAt: Long,
    val hits: Int
)

/** Audit rows hold event codes only. Never prompts, responses, inputs or outputs. */
enum class AuditEvent { STORED, REFUSED, FEEDBACK_ACCEPT, FEEDBACK_REJECT, EVICTED, DELETED, RESET, EXPORTED }

data class AuditRow(val id: Long, val ts: Long, val event: String, val task: String, val code: String, val n: Int)

data class ScoredExample(val row: ExampleRow, val cosine: Float, val score: Float)
data class GlossaryHit(val term: String, val canonical: String)
data class Prior(val value: String, val confidence: Float, val samples: Int)
data class MemoryStats(
    val examples: Int,
    val glossary: Int,
    val prefs: Int,
    val cache: Int,
    val audit: Int,
    val pastPrints: Int = 0,
    val approxBytes: Long
)

sealed interface RecordOutcome {
    data class Stored(val id: String, val redactions: Map<String, Int>) : RecordOutcome
    data class Refused(val reason: RefuseReason) : RecordOutcome
}

enum class MemoryKind { EXAMPLE, GLOSSARY, PREF, CACHE, AUDIT, HISTORY }

/** Pure scoring rules, kept separate so they can be unit tested and tuned from the eval. */
object MemoryScoring {
    fun afterAccept(q: Float): Float = (q + 0.05f).coerceAtMost(1f)
    fun afterReject(q: Float): Float = (q - 0.25f).coerceAtLeast(0f)

    /** Retrieval score: similarity weighted by quality (a bad example needs a better match to win). */
    fun retrievalScore(cosine: Float, quality: Float): Float = cosine * (0.5f + 0.5f * quality)

    /** Higher = more worth keeping. Eviction removes the lowest first. */
    fun keepScore(m: ExampleMeta, now: Long): Float {
        val ageDays = ((now - maxOf(m.lastUsedAt, m.createdAt)).coerceAtLeast(0)) / 86_400_000.0
        val recency = exp(-ageDays / 45.0).toFloat()
        val usage = minOf(m.useCount, 10) / 10f
        return m.quality * 0.6f + recency * 0.25f + usage * 0.15f
    }
}
