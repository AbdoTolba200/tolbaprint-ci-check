package com.mtolba.printerhubpro.brain.memory.room

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Accepted answers kept as few-shot examples. inputText is already PII-cleaned. embedding = float32 LE blob. */
@Entity(
    tableName = "mem_example",
    indices = [
        Index(value = ["task", "embedderId"]),
        Index(value = ["task", "inputHash"], unique = true)
    ]
)
data class MemExampleEntity(
    @PrimaryKey val id: String,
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
)

@Entity(tableName = "glossary", indices = [Index(value = ["term"], unique = true)])
data class GlossaryEntity(
    @PrimaryKey val id: String,
    val term: String,
    val canonical: String,
    val lang: String,
    val source: String,
    val hits: Int,
    val updatedAt: Long
)

@Entity(tableName = "pref_prior", primaryKeys = ["scope", "prefKey", "prefValue"])
data class PrefPriorEntity(
    val scope: String,
    val prefKey: String,
    val prefValue: String,
    val count: Int,
    val updatedAt: Long
)

@Entity(tableName = "cache", indices = [Index(value = ["expiresAt"])])
data class CacheEntity(
    @PrimaryKey val cacheKey: String,
    val task: String,
    val valueJson: String,
    val createdAt: Long,
    val expiresAt: Long,
    val hits: Int
)

/** One successful print: enum keys and counts only, no file names. */
@Entity(tableName = "past_print", indices = [Index(value = ["printerId", "ts"])])
data class PastPrintEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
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

/** Event codes only. There is deliberately no column that could hold a prompt, input, output or response. */
@Entity(tableName = "audit")
data class AuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val ts: Long,
    val event: String,
    val task: String,
    val code: String,
    val n: Int
)
