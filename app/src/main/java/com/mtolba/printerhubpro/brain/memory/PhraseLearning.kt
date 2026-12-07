package com.mtolba.printerhubpro.brain.memory

import com.mtolba.printerhubpro.brain.BrainMeta
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.LocalTextRequest
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.brain.SuggestionGate
import com.mtolba.printerhubpro.brain.TextRequestReader
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.exp
import kotlin.math.ln

data class PhrasePolicy(
    val maxRows: Int = 1_000,
    /** A stored phrase counts as a neighbour only at or above this cosine (hashed lexical embedder). */
    val minCosine: Float = 0.80f,
    val k: Int = 5,
    /** A field is proposed only with this many agreeing occurrences (a repeat of one phrase counts each time). */
    val minSupport: Int = 2,
    /** ... and when this share of the neighbours' weight agrees (rows that left the field alone vote "keep"). */
    val minShare: Float = 0.8f,
    val halfLifeDays: Double = 60.0,
    val minWeight: Float = 0.05f,
    val repeatGapMs: Long = 10 * 60 * 1000L,
    val pendingTtlMs: Long = 10 * 60 * 1000L,
    val staleDays: Long = 365L,
    val maxSupportPerRow: Int = 3
)

data class PhraseItem(val id: String, val phrase: String, val settings: Map<String, String>, val count: Int, val createdAt: Long)

/**
 * Learns, on the device, which settings the user ends up with after typing a phrase, and proposes
 * them next time. It is memory and nearest-neighbour matching, not training.
 *
 * What it can do: read a phrase, change a proposal's fields, write after the final confirmed choice.
 * What it cannot do: it has no reference to a print, a payload or a submit. A proposal is data;
 * the UI applies it only when the user confirms, and the print flow still asks him.
 *
 * Rules enforced here:
 *  - nothing is read or written unless [controls] is active (user switch on, kill switch off);
 *  - only phrases that [PhraseCleaner] accepts are stored: closed vocabulary words, no digits, no names;
 *  - only the fields the phrase changed (final minus the draft it started from) are stored, never copies;
 *  - a row is written only from the user's final choice ([onFinalChoice]), never from a model's answer;
 *  - a learned value fills only a field the rules and the on-device model left alone, and each value
 *    passes the same gate (printer capability check) before it is proposed;
 *  - a value needs repeats ([PhrasePolicy.minSupport]) and agreement ([PhrasePolicy.minShare]); conflicts abstain;
 *  - weights decay with age; a dismissal or a changed proposal lowers the rows' quality and may delete them.
 */
class PhraseLearning(
    private val repo: MemoryRepository,
    private val embedder: Embedder,
    val controls: LearningControls,
    private val policy: PhrasePolicy = PhrasePolicy(),
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Mutex()

    private class Pending(
        val phrase: String,
        val baseline: SettingsChoice,
        val proposed: Map<String, String>,
        val applied: Map<String, String>,
        val rowIds: List<String>,
        val atMs: Long
    )

    /** RAM only, one per scope (printer id). Holds the cleaned phrase, never the raw text. */
    private val pending = ConcurrentHashMap<String, Pending>()

    fun enabled(): Boolean = controls.active()

    // ------------------------------------------------------------------ reading

    /**
     * [routed] is what the rules and the on-device model made of the typed request. Learned values are
     * added only to fields it left at the draft, one by one, each through [gate]. Returns [routed]
     * itself when nothing is added. Never throws.
     */
    suspend fun overlay(scope: String, request: LocalTextRequest, routed: BrainResult.Settings, gate: SuggestionGate): BrainResult.Settings {
        try {
            if (!controls.active()) { pending.remove(scope); return routed }
            val phrase = (PhraseCleaner.clean(request.text.read()) as? PhraseCleaner.Result.Clean)?.text
            if (phrase == null) { pending.remove(scope); return routed }
            val hint = hintFor(phrase)
            var cand = routed.suggestion
            val applied = LinkedHashMap<String, String>()
            val structured = request.structuredRequest()
            if (hint != null) for ((key, value) in hint.fields) {
                if (valueOf(cand, key) != valueOf(request.current, key)) continue // rules or model already spoke
                val next = with(cand, key, value) ?: continue
                if (next == cand) continue
                val meta = BrainMeta(0.6f, routed.meta.source, ReasonKey.FROM_REQUEST)
                val checked = gate.validate(structured, BrainResult.Settings(next, meta)) as? BrainResult.Settings ?: continue
                if (checked.suggestion != next) continue // the gate would change it: not proposed
                cand = next
                applied[key] = value
            }
            val proposed = TextRequestReader.changedValues(request.current, cand).filterKeys { it != "copies" }
            pending[scope] = Pending(
                phrase, request.current, proposed, applied,
                if (applied.isEmpty()) emptyList() else hint!!.rowIds, now()
            )
            if (applied.isEmpty()) return routed
            return BrainResult.Settings(
                cand,
                BrainMeta(maxOf(routed.meta.confidence, 0.6f), routed.meta.source, ReasonKey.FROM_REQUEST),
                refused = routed.refused,
                refusalCode = routed.refusalCode
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return routed
        }
    }

    private class Neighbour(val row: ExampleRow, val fields: Map<String, String>, val w: Float, val support: Int)
    private class Hint(val fields: Map<String, String>, val rowIds: List<String>)

    private suspend fun hintFor(phrase: String): Hint? {
        val t = now()
        val q = embedder.embed(phrase)
        val nb = repo.examplesForTask(TASK, embedder.id).mapNotNull { r ->
            val cos = VecMath.cosine(q, VecMath.fromBytes(r.embedding))
            if (cos < policy.minCosine) return@mapNotNull null
            val w = weight(r, t)
            val sup = support(r)
            if (w < policy.minWeight || sup < 1) return@mapNotNull null
            val f = decode(r.outputJson)
            if (f.isEmpty()) null else Neighbour(r, f, w * cos, sup)
        }.sortedByDescending { it.w }.take(policy.k)
        if (nb.isEmpty()) return null
        val out = LinkedHashMap<String, String>()
        for (key in KEYS) {
            val votes = HashMap<String, Float>()
            val sup = HashMap<String, Int>()
            for (n in nb) {
                val v = n.fields[key] ?: KEEP
                votes[v] = (votes[v] ?: 0f) + n.w
                sup[v] = (sup[v] ?: 0) + n.support
            }
            val top = votes.maxByOrNull { it.value } ?: continue
            if (top.key == KEEP) continue
            val total = votes.values.sum()
            if (total <= 0f || top.value / total < policy.minShare) continue
            if ((sup[top.key] ?: 0) < policy.minSupport) continue
            out[key] = top.key
        }
        if (out.isEmpty()) return null
        val ids = nb.filter { n -> out.any { (k, v) -> n.fields[k] == v } }.map { it.row.id }
        return Hint(out, ids)
    }

    // ------------------------------------------------------------------ writing

    /**
     * The user's final choice after he confirmed. Call it only from the path that follows his own
     * confirmed submit. [finalChoice] is compared with the draft the typed request started from. A
     * stale or missing typed request, an inactive layer, or nothing changed means nothing is stored.
     */
    suspend fun onFinalChoice(scope: String, finalChoice: SettingsChoice) {
        val p = pending.remove(scope) ?: return
        try {
            if (!controls.active()) return
            if (now() - p.atMs > policy.pendingTtlMs) return
            val diff = TextRequestReader.changedValues(p.baseline, finalChoice).filterKeys { it != "copies" }
            if (p.rowIds.isNotEmpty()) {
                val kept = p.applied.all { (k, v) -> diff[k] == v }
                for (id in p.rowIds) feedback(id, kept)
            }
            if (diff.isEmpty()) return
            val corrected = diff != p.proposed
            store(p.phrase, diff, corrected)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // learning is best effort and must never reach the print result
        }
    }

    /** The user dismissed the proposal for [scope]. Nothing is stored; the rows behind it lose weight. */
    suspend fun dismiss(scope: String) {
        val p = pending.remove(scope) ?: return
        try {
            if (controls.active()) for (id in p.rowIds) feedback(id, false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }

    private suspend fun store(phrase: String, diff: Map<String, String>, corrected: Boolean) = lock.withLock {
        val answer = encode(diff) ?: return
        val t = now()
        val hash = LearningStore.sha256("$phrase|$answer")
        val existing = repo.findExample(TASK, hash)
        if (existing != null) {
            if (t - existing.lastUsedAt >= policy.repeatGapMs) {
                repo.updateExampleFeedback(existing.id, MemoryScoring.afterAccept(existing.quality), existing.acceptCount + 1, existing.rejectCount, t)
            }
            return
        }
        val q = if (corrected) 0.7f else 0.5f
        repo.insertExample(
            ExampleRow(
                id = LearningStore.sha256("$TASK|$hash|$t").take(24), task = TASK, inputText = phrase, inputHash = hash,
                outputJson = answer, source = if (corrected) "PHRASE_CORRECTED" else "PHRASE_CONFIRMED", quality = q,
                createdAt = t, lastUsedAt = t, useCount = 0, acceptCount = 1, rejectCount = 0,
                lang = TextNorm.language(phrase), embedderId = embedder.id,
                embedding = VecMath.toBytes(embedder.embed(phrase))
            )
        )
        repo.addAudit(t, AuditEvent.STORED.name, TASK, if (corrected) "CORRECTED" else "CONFIRMED", 1)
        enforceCaps(t)
    }

    private suspend fun feedback(id: String, accepted: Boolean) = lock.withLock {
        val row = repo.getExample(id) ?: return
        if (row.task != TASK) return
        val q = if (accepted) MemoryScoring.afterAccept(row.quality) else MemoryScoring.afterReject(row.quality)
        if (!accepted && q < MIN_KEEP_QUALITY) {
            repo.deleteExamples(listOf(id))
            repo.addAudit(now(), AuditEvent.EVICTED.name, TASK, "LOW_QUALITY", 1)
            return
        }
        repo.updateExampleFeedback(id, q, row.acceptCount + if (accepted) 1 else 0, row.rejectCount + if (accepted) 0 else 1, now())
        repo.addAudit(now(), (if (accepted) AuditEvent.FEEDBACK_ACCEPT else AuditEvent.FEEDBACK_REJECT).name, TASK, "", 1)
    }

    private suspend fun enforceCaps(t: Long) {
        val rows = repo.examplesForTask(TASK, embedder.id)
        val stale = rows.filter { (t - it.lastUsedAt) / DAY > policy.staleDays && it.acceptCount < 3 }.map { it.id }
        if (stale.isNotEmpty()) repo.deleteExamples(stale)
        val left = rows.filter { it.id !in stale }
        if (left.size <= policy.maxRows) return
        val victims = left.sortedBy { MemoryScoring.keepScore(ExampleMeta(it.id, it.quality, it.createdAt, it.lastUsedAt, it.useCount), t) }
            .take(left.size - policy.maxRows).map { it.id }
        val n = repo.deleteExamples(victims)
        repo.addAudit(t, AuditEvent.EVICTED.name, TASK, "CAP", n)
    }

    // ------------------------------------------------------------------ user controls

    fun setEnabled(enabled: Boolean) {
        controls.setUserEnabled(enabled)
        if (!enabled) pending.clear()
    }

    suspend fun count(): Int = repo.examplesForTask(TASK, embedder.id).size

    suspend fun list(limit: Int, offset: Int): List<PhraseItem> =
        repo.listExamples(Int.MAX_VALUE, 0).filter { it.task == TASK }
            .drop(offset.coerceAtLeast(0)).take(limit.coerceIn(1, 200))
            .map { PhraseItem(it.id, it.inputText, settingsOf(decode(it.outputJson)), support(it).coerceAtLeast(0), it.createdAt) }

    suspend fun delete(id: String): Boolean = lock.withLock {
        val row = repo.getExample(id) ?: return false
        if (row.task != TASK) return false
        val n = repo.deleteExamples(listOf(id))
        if (n > 0) repo.addAudit(now(), AuditEvent.DELETED.name, TASK, "USER", n)
        n > 0
    }

    /** Deletes every learned phrase (other memory is untouched; the full reset is LearningStore.reset). */
    suspend fun reset(): Int = lock.withLock {
        pending.clear()
        val ids = repo.listExamples(Int.MAX_VALUE, 0).filter { it.task == TASK }.map { it.id }
        val n = if (ids.isEmpty()) 0 else repo.deleteExamples(ids)
        repo.addAudit(now(), AuditEvent.RESET.name, TASK, "USER", n)
        n
    }

    // ------------------------------------------------------------------ helpers

    private fun weight(r: ExampleRow, t: Long): Float {
        val ageDays = ((t - r.lastUsedAt).coerceAtLeast(0)) / DAY.toDouble()
        return (r.quality * exp(-ln(2.0) * ageDays / policy.halfLifeDays)).toFloat()
    }

    private fun support(r: ExampleRow): Int = (r.acceptCount - r.rejectCount).coerceIn(0, policy.maxSupportPerRow)

    companion object {
        const val TASK = "TYPED_PHRASE"
        private const val KEEP = "\u0000keep"
        private const val DAY = 86_400_000L
        private const val MIN_KEEP_QUALITY = 0.15f

        /** Storage keys (short, enum names as values) and the TextRequestReader key each one maps to. */
        private val KEYMAP = linkedMapOf("paperSize" to "paper", "colorMode" to "color", "duplexMode" to "duplex", "quality" to "quality", "paperSource" to "tray")
        private val KEYS = KEYMAP.keys.toList()

        private fun encode(diff: Map<String, String>): String? {
            val parts = KEYMAP.mapNotNull { (k, s) -> diff[k]?.let { "$s=$it" } }
            return parts.joinToString(";").takeIf { parts.isNotEmpty() }
        }

        private fun decode(json: String): Map<String, String> {
            val rev = KEYMAP.entries.associate { it.value to it.key }
            val out = LinkedHashMap<String, String>()
            for (part in json.split(';')) {
                val k = rev[part.substringBefore('=')] ?: continue
                val v = part.substringAfter('=', "")
                if (v.isNotEmpty()) out[k] = v
            }
            return out
        }

        private fun settingsOf(fields: Map<String, String>): Map<String, String> = fields

        private fun valueOf(c: SettingsChoice, key: String): String? = when (key) {
            "paperSize" -> c.paperSize.name
            "colorMode" -> c.colorMode.name
            "duplexMode" -> c.duplexMode.name
            "quality" -> c.quality.name
            "paperSource" -> c.paperSource.name
            else -> null
        }

        private fun with(c: SettingsChoice, key: String, v: String): SettingsChoice? = try {
            when (key) {
                "paperSize" -> c.copy(paperSize = PaperSize.valueOf(v))
                "colorMode" -> c.copy(colorMode = ColorMode.valueOf(v))
                "duplexMode" -> c.copy(duplexMode = DuplexMode.valueOf(v))
                "quality" -> c.copy(quality = PrintQuality.valueOf(v))
                "paperSource" -> c.copy(paperSource = PaperSource.valueOf(v))
                else -> null
            }
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}
