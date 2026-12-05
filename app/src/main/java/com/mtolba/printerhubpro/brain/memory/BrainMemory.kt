package com.mtolba.printerhubpro.brain.memory

import com.mtolba.printerhubpro.brain.ActionKey
import com.mtolba.printerhubpro.brain.BrainMeta
import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.FaultCode
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.MemoryExample
import com.mtolba.printerhubpro.brain.MemoryStore
import com.mtolba.printerhubpro.brain.PastPrint
import com.mtolba.printerhubpro.brain.PrintHistorySource
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/**
 * Bridge between the brain seams (MemoryStore, PrintHistorySource) and [LearningStore].
 * Pure Kotlin: it depends only on the brain package types and the model enums.
 *
 * Storage format. A request becomes a flat key text of closed enum names and buckets, for example
 * `task=SUGGEST_SETTINGS;fmt=PDF;pages=2_5;files=1;hint=PHOTO;paper=A4;color=AUTO;...`. An answer becomes
 * `paper=A4;color=MONO;...;conf=85;src=CLOUD;reason=RULE`. Both contain only enum names and small integers,
 * so the PII cleaner passes them unchanged, they can be decoded back, and nothing free-form is ever stored.
 * Printer ids and printer facts are NOT stored: a retrieved example is rebuilt with the CURRENT request's
 * printer facts, with empty history, and with page and file counts at the bucket midpoint.
 *
 * Only CLOUD answers are stored: [recordAccepted] ignores any other source and any result whose task
 * does not match the request.
 *
 * AcceptanceEvidence(true, true) is valid ONLY when [recordAccepted] is reached through
 * BrainRouter.onAccepted, after the validators (gate) passed and the user accepted. Do not call it from
 * anywhere else.
 */
class BrainMemory(private val store: LearningStore) : MemoryStore, PrintHistorySource {

    override suspend fun examples(request: BrainRequest, limit: Int): List<MemoryExample> {
        val key = BrainCodec.requestKey(request) ?: return emptyList()
        val rows = try {
            store.retrieve(request.task.name, key, limit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return emptyList()
        }
        return rows.mapNotNull { s ->
            val req = BrainCodec.decodeRequest(s.row.inputText, request) ?: return@mapNotNull null
            val ans = BrainCodec.decodeAnswer(req.task, s.row.outputJson) ?: return@mapNotNull null
            MemoryExample(req, ans)
        }
    }

    override suspend fun recordAccepted(request: BrainRequest, result: BrainResult) {
        if (request.task != result.task) return
        val key = BrainCodec.requestKey(request) ?: return
        val answer = BrainCodec.encodeAnswer(result) ?: return
        // Parent rule, enforced here too: only accepted CLOUD answers are ever remembered.
        if (result.meta.source != BrainSource.CLOUD) return
        try {
            store.recordAccepted(request.task.name, key, answer, ExampleSource.CLOUD_ACCEPTED, AcceptanceEvidence(validatorsPassed = true, userAccepted = true))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // memory is best effort: never break the print flow
        }
    }

    override suspend fun recent(printerId: String, limit: Int): List<PastPrint> =
        store.recentPrints(printerId, limit).mapNotNull { r ->
            try {
                PastPrint(
                    printerId = r.printerId,
                    kind = DocKind.valueOf(r.fileKind),
                    choice = SettingsChoice(
                        paperSize = PaperSize.valueOf(r.paper),
                        colorMode = ColorMode.valueOf(r.color),
                        duplexMode = DuplexMode.valueOf(r.duplex),
                        quality = PrintQuality.valueOf(r.quality),
                        paperSource = PaperSource.valueOf(r.paperSource)
                    ),
                    atMillis = r.ts,
                    succeeded = true
                )
            } catch (e: IllegalArgumentException) {
                null
            }
        }

    /**
     * Call once after a print was really submitted and accepted by the print path. Returns false (and
     * writes nothing) if [print] did not succeed. [copies] only feeds the preference priors.
     */
    suspend fun recordPrint(print: PastPrint, copies: Int): Boolean = store.recordSuccessfulPrint(
        printerId = print.printerId,
        fileKind = print.kind.name,
        paper = print.choice.paperSize.name,
        color = print.choice.colorMode.name,
        duplex = print.choice.duplexMode.name,
        quality = print.choice.quality.name,
        paperSource = print.choice.paperSource.name,
        copies = copies,
        submitSucceeded = print.succeeded
    )
}

/** Flat, decodable text forms of requests and answers (see [BrainMemory]). */
object BrainCodec {

    fun requestKey(r: BrainRequest): String? = when (r) {
        is BrainRequest.SuggestSettings -> kv(
            "task" to r.task.name, "fmt" to r.doc.format.name, "pages" to pageBucket(r.doc.pageCount),
            "files" to fileBucket(r.doc.fileCount), "hint" to (r.doc.kindHint?.name ?: "NONE"),
            "paper" to r.current.paperSize.name, "color" to r.current.colorMode.name,
            "duplex" to r.current.duplexMode.name, "quality" to r.current.quality.name,
            "source" to r.current.paperSource.name
        )
        is BrainRequest.ExplainFault -> kv("task" to r.task.name, "fault" to r.fault.name)
        is BrainRequest.ClassifyDocument -> kv(
            "task" to r.task.name, "fmt" to r.doc.format.name,
            "pages" to pageBucket(r.doc.pageCount), "files" to fileBucket(r.doc.fileCount)
        )
        is BrainRequest.NameScan -> null // dates and sequence numbers: nothing worth learning
    }

    fun encodeAnswer(r: BrainResult): String? {
        val meta = "conf" to (r.meta.confidence * 100).roundToInt().toString()
        val tail = arrayOf(meta, "src" to r.meta.source.name, "reason" to r.meta.reason.name)
        return when (r) {
            is BrainResult.Settings -> kv(
                "paper" to r.suggestion.paperSize.name, "color" to r.suggestion.colorMode.name,
                "duplex" to r.suggestion.duplexMode.name, "quality" to r.suggestion.quality.name,
                "source" to r.suggestion.paperSource.name, *tail
            )
            is BrainResult.Fault -> kv("fault" to r.fault.name, "actions" to r.actions.joinToString(",") { it.name }, *tail)
            is BrainResult.Classification -> kv("kind" to r.kind.name, *tail)
            is BrainResult.ScanName -> null
            // A question is not an accepted answer: remembering it would teach the model that asking
            // was the answer to that request.
            is BrainResult.Ask -> null
        }
    }

    fun decodeRequest(key: String, current: BrainRequest): BrainRequest? = try {
        val m = parse(key)
        when (current) {
            is BrainRequest.SuggestSettings -> {
                if (m["task"] != current.task.name) null
                else BrainRequest.SuggestSettings(
                    printer = current.printer,
                    doc = DocFacts(
                        FileFormat.valueOf(m.getValue("fmt")), pageMid(m.getValue("pages")), fileMid(m.getValue("files")),
                        m.getValue("hint").let { if (it == "NONE") null else DocKind.valueOf(it) }
                    ),
                    history = emptyList(),
                    current = SettingsChoice(
                        PaperSize.valueOf(m.getValue("paper")), ColorMode.valueOf(m.getValue("color")),
                        DuplexMode.valueOf(m.getValue("duplex")), PrintQuality.valueOf(m.getValue("quality")),
                        PaperSource.valueOf(m.getValue("source"))
                    )
                )
            }
            is BrainRequest.ExplainFault ->
                if (m["task"] != current.task.name) null
                else BrainRequest.ExplainFault(FaultCode.valueOf(m.getValue("fault")), current.printer)
            is BrainRequest.ClassifyDocument ->
                if (m["task"] != current.task.name) null
                else BrainRequest.ClassifyDocument(
                    DocFacts(FileFormat.valueOf(m.getValue("fmt")), pageMid(m.getValue("pages")), fileMid(m.getValue("files")))
                )
            is BrainRequest.NameScan -> null
        }
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: NoSuchElementException) {
        null
    }

    fun decodeAnswer(task: com.mtolba.printerhubpro.brain.TaskType, text: String): BrainResult? = try {
        val m = parse(text)
        val conf = (m.getValue("conf").toInt().coerceIn(0, 100)) / 100f
        val meta = BrainMeta(conf, BrainSource.valueOf(m.getValue("src")), ReasonKey.valueOf(m.getValue("reason")))
        when (task) {
            com.mtolba.printerhubpro.brain.TaskType.SUGGEST_SETTINGS -> BrainResult.Settings(
                SettingsChoice(
                    PaperSize.valueOf(m.getValue("paper")), ColorMode.valueOf(m.getValue("color")),
                    DuplexMode.valueOf(m.getValue("duplex")), PrintQuality.valueOf(m.getValue("quality")),
                    PaperSource.valueOf(m.getValue("source"))
                ), meta
            )
            com.mtolba.printerhubpro.brain.TaskType.EXPLAIN_FAULT -> BrainResult.Fault(
                FaultCode.valueOf(m.getValue("fault")),
                m.getValue("actions").split(',').filter { it.isNotEmpty() }.map { ActionKey.valueOf(it) }, meta
            )
            com.mtolba.printerhubpro.brain.TaskType.CLASSIFY_DOCUMENT ->
                BrainResult.Classification(DocKind.valueOf(m.getValue("kind")), meta)
            com.mtolba.printerhubpro.brain.TaskType.NAME_SCAN -> null
            // Chat is prose, not a BrainResult. It is stored nowhere, so there is nothing to decode.
            com.mtolba.printerhubpro.brain.TaskType.CHAT -> null
        }
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: NoSuchElementException) {
        null
    }

    fun pageBucket(n: Int) = when {
        n <= 1 -> "1"
        n <= 5 -> "2_5"
        n <= 20 -> "6_20"
        else -> "21_up"
    }

    fun fileBucket(n: Int) = if (n <= 1) "1" else "2_up"

    private fun pageMid(b: String) = when (b) {
        "1" -> 1; "2_5" -> 3; "6_20" -> 10; "21_up" -> 30
        else -> throw IllegalArgumentException("bad pages bucket")
    }

    private fun fileMid(b: String) = when (b) {
        "1" -> 1; "2_up" -> 3
        else -> throw IllegalArgumentException("bad files bucket")
    }

    private fun kv(vararg p: Pair<String, String>) = p.joinToString(";") { it.first + "=" + it.second }

    private fun parse(s: String): Map<String, String> =
        s.split(';').associate {
            val i = it.indexOf('=')
            require(i > 0) { "bad pair" }
            it.substring(0, i) to it.substring(i + 1)
        }
}
