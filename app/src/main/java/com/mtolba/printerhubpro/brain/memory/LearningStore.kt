package com.mtolba.printerhubpro.brain.memory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

/**
 * On-device learning memory. This is memory, not training: accepted answers, a glossary, preference
 * priors and a cache, all local. The decision layer reads from it; it never decides or submits anything.
 *
 * Write rules enforced here (structurally, not by convention):
 *  - nothing is stored without [AcceptanceEvidence] (validators passed AND user accepted);
 *  - every text goes through [PiiCleaner] first and may be refused;
 *  - caps (examples, rows, bytes) are enforced after every write;
 *  - the audit table records event codes only, never inputs or outputs.
 */
class LearningStore(
    private val repo: MemoryRepository,
    private val embedder: Embedder,
    private val cleaner: PiiCleaner = PiiCleaner(),
    private val policy: MemoryPolicy = MemoryPolicy(),
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Mutex()

    // ---------------------------------------------------------------- examples

    suspend fun recordAccepted(
        task: String,
        rawInput: String,
        outputJson: String,
        source: ExampleSource,
        evidence: AcceptanceEvidence
    ): RecordOutcome = lock.withLock {
        if (!evidence.validatorsPassed) return refuse(task, RefuseReason.NOT_VALIDATED)
        if (!evidence.userAccepted) return refuse(task, RefuseReason.NOT_ACCEPTED)
        val cleaned = when (val c = cleaner.clean(rawInput)) {
            is CleanResult.Refused -> return refuse(task, c.reason)
            is CleanResult.Clean -> c
        }
        // The output is a structured answer (enum keys, numbers). It must not carry free text PII either.
        if (outputJson.length > policy.maxOutputChars) return refuse(task, RefuseReason.TOO_LONG)
        when (val o = cleaner.clean(outputJson)) {
            is CleanResult.Refused -> return refuse(task, o.reason)
            is CleanResult.Clean -> if (o.text != outputJson.trim()) {
                return refuse(task, RefuseReason.CONTAINS_PLACEHOLDER_IN_OUTPUT)
            }
        }
        val t = now()
        val hash = sha256(TextNorm.fold(cleaned.text))
        val existing = repo.findExample(task, hash)
        if (existing != null) {
            if (existing.outputJson == outputJson.trim()) {
                repo.updateExampleFeedback(
                    existing.id, MemoryScoring.afterAccept(existing.quality),
                    existing.acceptCount + 1, existing.rejectCount, t
                )
                audit(AuditEvent.FEEDBACK_ACCEPT, task, "SAME", 1)
                return RecordOutcome.Stored(existing.id, cleaned.replacements)
            }
            repo.deleteExamples(listOf(existing.id)) // the user now wants a different answer for the same input
        }
        val id = sha256("$task|$hash|$t").take(24)
        repo.insertExample(
            ExampleRow(
                id = id, task = task, inputText = cleaned.text, inputHash = hash,
                outputJson = outputJson.trim(), source = source.name, quality = source.startQuality,
                createdAt = t, lastUsedAt = t, useCount = 0, acceptCount = 1, rejectCount = 0,
                lang = TextNorm.language(cleaned.text), embedderId = embedder.id,
                embedding = VecMath.toBytes(embedder.embed(cleaned.text))
            )
        )
        audit(AuditEvent.STORED, task, source.name, 1)
        enforceCaps()
        RecordOutcome.Stored(id, cleaned.replacements)
    }

    /** The user dismissed or undid a suggestion that came from this example. */
    suspend fun recordFeedback(id: String, accepted: Boolean): Unit = lock.withLock {
        val row = repo.getExample(id) ?: return
        val q = if (accepted) MemoryScoring.afterAccept(row.quality) else MemoryScoring.afterReject(row.quality)
        if (!accepted && q < policy.dropBelowQuality) {
            repo.deleteExamples(listOf(id))
            audit(AuditEvent.EVICTED, row.task, "LOW_QUALITY", 1)
            return
        }
        repo.updateExampleFeedback(
            id, q,
            row.acceptCount + if (accepted) 1 else 0,
            row.rejectCount + if (accepted) 0 else 1,
            now()
        )
        audit(if (accepted) AuditEvent.FEEDBACK_ACCEPT else AuditEvent.FEEDBACK_REJECT, row.task, "", 1)
    }

    /**
     * Few-shot retrieval: the best [k] (1..maxK) examples of [task] for [rawQuery], by cosine weighted by
     * quality. Returns empty when the query itself cannot be cleaned (so nothing risky is ever matched).
     * Examples whose output equals one already picked are skipped, so the prompt shows distinct answers.
     */
    suspend fun retrieve(task: String, rawQuery: String, k: Int = 3): List<ScoredExample> {
        val cleaned = (cleaner.clean(rawQuery) as? CleanResult.Clean) ?: return emptyList()
        val q = embedder.embed(cleaned.text)
        val rows = repo.examplesForTask(task, embedder.id)
        val scored = rows.mapNotNull { r ->
            val cos = VecMath.cosine(q, VecMath.fromBytes(r.embedding))
            if (cos < policy.minRetrievalCosine) null
            else ScoredExample(r, cos, MemoryScoring.retrievalScore(cos, r.quality))
        }.sortedByDescending { it.score }
        val picked = ArrayList<ScoredExample>()
        val seenOutputs = HashSet<String>()
        for (s in scored) {
            if (picked.size >= k.coerceIn(1, policy.maxK)) break
            if (seenOutputs.add(s.row.outputJson)) picked.add(s)
        }
        if (picked.isNotEmpty()) lock.withLock { repo.touchExamples(picked.map { it.row.id }, now()) }
        return picked
    }

    // ---------------------------------------------------------------- glossary

    /** A term the user corrected to a canonical meaning (e.g. a dialect word to a setting key). */
    suspend fun learnGlossary(
        term: String,
        canonical: String,
        source: ExampleSource,
        evidence: AcceptanceEvidence
    ): RecordOutcome = lock.withLock {
        if (!evidence.validatorsPassed) return refuse("glossary", RefuseReason.NOT_VALIDATED)
        if (!evidence.userAccepted) return refuse("glossary", RefuseReason.NOT_ACCEPTED)
        val ct = (cleaner.clean(term) as? CleanResult.Clean)
        val cc = (cleaner.clean(canonical) as? CleanResult.Clean)
        if (ct == null || cc == null || ct.replacements.isNotEmpty() || cc.replacements.isNotEmpty()) {
            return refuse("glossary", RefuseReason.TOO_MUCH_REDACTED)
        }
        val key = TextNorm.fold(ct.text)
        if (key.isEmpty() || key.length > 40 || key.split(' ').size > 4) return refuse("glossary", RefuseReason.TOO_LONG)
        val id = sha256(key).take(24)
        repo.upsertGlossary(
            GlossaryRow(id, key, cc.text.trim(), TextNorm.language(ct.text), source.name, 0, now())
        )
        audit(AuditEvent.STORED, "glossary", source.name, 1)
        repo.trimGlossary(policy.maxGlossary)
        RecordOutcome.Stored(id, emptyMap())
    }

    /** Glossary entries whose term occurs in [text] as whole words (after Arabic folding). */
    suspend fun glossaryMatches(text: String): List<GlossaryHit> {
        val padded = " " + TextNorm.fold(text) + " "
        val hits = repo.allGlossary().filter { padded.contains(" " + it.term + " ") }
        if (hits.isNotEmpty()) repo.bumpGlossaryHits(hits.map { it.id })
        return hits.sortedByDescending { it.term.length }.map { GlossaryHit(it.term, it.canonical) }
    }

    // ---------------------------------------------------------------- preference priors

    /** Count one accepted choice, e.g. scope = printer id, key = "duplex", value = "long_edge". */
    suspend fun observePref(scope: String, prefKey: String, prefValue: String): Unit = lock.withLock {
        if (scope.length > 80 || prefKey.length > 40 || prefValue.length > 40) return
        if (SAFE_TOKEN.matchEntire(prefKey) == null || SAFE_TOKEN.matchEntire(prefValue) == null) return
        repo.incrementPref(scope, prefKey, prefValue, now())
        val rows = repo.prefRows(scope, prefKey)
        val total = rows.sumOf { it.count }
        if (total > policy.prefDecayAbove) {
            val t = now()
            repo.replacePrefGroup(scope, prefKey, rows.map { it.copy(count = it.count / 2, updatedAt = t) }.filter { it.count > 0 })
        }
        repo.trimPrefs(policy.maxPrefRows)
    }

    /** Most frequent value with a smoothed confidence, or null with fewer than prefMinSamples observations. */
    suspend fun topPrior(scope: String, prefKey: String): Prior? {
        val rows = repo.prefRows(scope, prefKey)
        val total = rows.sumOf { it.count }
        if (total < policy.prefMinSamples) return null
        val top = rows.maxWithOrNull(compareBy<PrefRow> { it.count }.thenBy { it.updatedAt }) ?: return null
        return Prior(top.prefValue, (top.count + 1f) / (total + 2f), total)
    }

    // ---------------------------------------------------------------- print history

    /**
     * Record one print that was really submitted and accepted by the printer path. The caller (print flow)
     * calls this only after a successful submit; [submitSucceeded] makes that explicit. Fields are enum keys
     * (letters, digits, _ . : -), never free text or file names. Also feeds the preference priors.
     */
    suspend fun recordSuccessfulPrint(
        printerId: String, fileKind: String, paper: String, color: String,
        duplex: String, quality: String, paperSource: String, copies: Int, submitSucceeded: Boolean
    ): Boolean {
        if (!submitSucceeded || copies !in 1..999) return false
        val fields = listOf(fileKind, paper, color, duplex, quality, paperSource)
        if (printerId.length > 80 || fields.any { it.length > 40 || SAFE_TOKEN.matchEntire(it) == null }) return false
        lock.withLock {
            repo.insertPastPrint(PastPrintRow(0, printerId, fileKind, paper, color, duplex, quality, paperSource, copies, now()))
            repo.trimPastPrints(policy.maxPastPrints)
        }
        observePref(printerId, "paper", paper)
        observePref(printerId, "color", color)
        observePref(printerId, "duplex", duplex)
        observePref(printerId, "quality", quality)
        observePref(printerId, "paperSource", paperSource)
        observePref(printerId, "copies", copies.toString())
        return true
    }

    /** Newest first. printerId = null returns prints for any printer. */
    suspend fun recentPrints(printerId: String?, limit: Int = 20): List<PastPrintRow> =
        repo.recentPastPrints(printerId, limit.coerceIn(1, 200))

    // ---------------------------------------------------------------- cache

    fun cacheKey(task: String, cleanedInput: String, schemaVersion: Int, producerId: String): String =
        sha256("$task|${TextNorm.fold(cleanedInput)}|v$schemaVersion|$producerId")

    suspend fun cacheGet(key: String): String? {
        val r = repo.getCache(key) ?: return null
        if (r.expiresAt <= now()) return null
        repo.bumpCacheHit(key)
        return r.valueJson
    }

    /** Cache an answer that already passed the validators. A cloud answer also needs the user's acceptance. */
    suspend fun cachePut(
        key: String,
        task: String,
        valueJson: String,
        source: ExampleSource,
        evidence: AcceptanceEvidence
    ): Boolean = lock.withLock {
        if (!evidence.validatorsPassed) return false
        if (source == ExampleSource.CLOUD_ACCEPTED && !evidence.userAccepted) return false
        if (valueJson.length > policy.maxOutputChars) return false
        val t = now()
        repo.putCache(CacheRow(key, task, valueJson, t, t + policy.cacheTtlMs, 0))
        repo.deleteExpiredCache(t)
        repo.trimCache(policy.maxCache)
        enforceCaps()
        true
    }

    // ---------------------------------------------------------------- user data controls

    suspend fun stats(): MemoryStats = repo.stats()

    suspend fun listExamples(limit: Int, offset: Int) = repo.listExamples(limit.coerceIn(1, 200), offset.coerceAtLeast(0))
    suspend fun listGlossary(limit: Int, offset: Int) = repo.listGlossary(limit.coerceIn(1, 200), offset.coerceAtLeast(0))
    suspend fun listPrefs(limit: Int, offset: Int) = repo.listPrefs(limit.coerceIn(1, 200), offset.coerceAtLeast(0))
    suspend fun listHistory(limit: Int, offset: Int) = repo.listPastPrints(limit.coerceIn(1, 200), offset.coerceAtLeast(0))
    suspend fun listAudit(limit: Int, offset: Int) = repo.listAudit(limit.coerceIn(1, 200), offset.coerceAtLeast(0))

    suspend fun delete(kind: MemoryKind, id: String): Boolean = lock.withLock {
        val n = when (kind) {
            MemoryKind.EXAMPLE -> repo.deleteExamples(listOf(id))
            MemoryKind.GLOSSARY -> repo.deleteGlossary(id)
            MemoryKind.PREF -> {
                val i = id.indexOf('|')
                if (i <= 0) 0 else repo.deletePrefGroup(id.substring(0, i), id.substring(i + 1))
            }
            MemoryKind.HISTORY -> id.toLongOrNull()?.let { repo.deletePastPrint(it) } ?: 0
            MemoryKind.CACHE, MemoryKind.AUDIT -> 0
        }
        if (n > 0) audit(AuditEvent.DELETED, kind.name, "USER", n)
        n > 0
    }

    /** Wipes everything the layer learned, including the audit rows, then writes one RESET row. */
    suspend fun reset(): Unit = lock.withLock {
        repo.resetAll()
        audit(AuditEvent.RESET, "all", "USER", 1)
    }

    /**
     * All user-visible data as JSON. Embeddings are left out (they are derived and large).
     * Learned typed phrases ([PhraseLearning.TASK] rows) are NEVER included, even when the user approves
     * an export: they are learned behaviour, not data he chose to export. They are listed and deleted
     * from the memory screen only.
     */
    suspend fun exportJson(): String = lock.withLock {
        val ex = repo.listExamples(Int.MAX_VALUE, 0).filter { it.task != PhraseLearning.TASK }.map {
            MiniJson.obj(
                "id" to MiniJson.str(it.id), "task" to MiniJson.str(it.task), "input" to MiniJson.str(it.inputText),
                "output" to MiniJson.str(it.outputJson), "source" to MiniJson.str(it.source),
                "quality" to MiniJson.num(it.quality), "createdAt" to MiniJson.num(it.createdAt)
            )
        }
        val gl = repo.listGlossary(Int.MAX_VALUE, 0).map {
            MiniJson.obj("term" to MiniJson.str(it.term), "canonical" to MiniJson.str(it.canonical), "source" to MiniJson.str(it.source))
        }
        val pf = repo.listPrefs(Int.MAX_VALUE, 0).map {
            MiniJson.obj(
                "scope" to MiniJson.str(it.scope), "key" to MiniJson.str(it.prefKey),
                "value" to MiniJson.str(it.prefValue), "count" to MiniJson.num(it.count)
            )
        }
        val hs = repo.listPastPrints(Int.MAX_VALUE, 0).map {
            MiniJson.obj(
                "printerId" to MiniJson.str(it.printerId), "fileKind" to MiniJson.str(it.fileKind),
                "paper" to MiniJson.str(it.paper), "color" to MiniJson.str(it.color), "duplex" to MiniJson.str(it.duplex),
                "quality" to MiniJson.str(it.quality), "paperSource" to MiniJson.str(it.paperSource), "copies" to MiniJson.num(it.copies), "ts" to MiniJson.num(it.ts)
            )
        }
        audit(AuditEvent.EXPORTED, "all", "USER", ex.size + gl.size + pf.size + hs.size)
        MiniJson.obj(
            "format" to MiniJson.str("tolbaprint-memory-v1"),
            "learnedPhrasesIncluded" to MiniJson.bool(false),
            "exportedAt" to MiniJson.num(now()),
            "examples" to MiniJson.arr(ex), "glossary" to MiniJson.arr(gl), "preferences" to MiniJson.arr(pf),
            "printHistory" to MiniJson.arr(hs)
        )
    }

    // ---------------------------------------------------------------- internals

    private suspend fun refuse(task: String, reason: RefuseReason): RecordOutcome.Refused {
        audit(AuditEvent.REFUSED, task, reason.name, 1)
        return RecordOutcome.Refused(reason)
    }

    private suspend fun audit(e: AuditEvent, task: String, code: String, n: Int) {
        repo.addAudit(now(), e.name, task.take(40), code.take(40), n)
        repo.trimAudit(policy.maxAudit)
    }

    /** Cache goes first, then the lowest keepScore examples, until count and size are within the caps. */
    private suspend fun enforceCaps() {
        var guard = 0
        while (guard++ < 200) {
            val s = repo.stats()
            val overCount = s.examples > policy.maxExamples
            val overBytes = s.approxBytes > policy.maxTotalBytes
            if (!overCount && !overBytes) return
            if (overBytes && s.cache > 0) {
                repo.trimCache(maxOf(0, s.cache - policy.evictBatch))
                continue
            }
            val t = now()
            val victims = repo.exampleMetas()
                .sortedBy { MemoryScoring.keepScore(it, t) }
                .take(policy.evictBatch)
                .map { it.id }
            if (victims.isEmpty()) return
            val n = repo.deleteExamples(victims)
            audit(AuditEvent.EVICTED, "example", "CAP", n)
        }
    }

    companion object {
        private val SAFE_TOKEN = Regex("[A-Za-z0-9_.:\\-]+")

        fun sha256(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
