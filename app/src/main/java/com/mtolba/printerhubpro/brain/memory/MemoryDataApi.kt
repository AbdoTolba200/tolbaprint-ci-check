package com.mtolba.printerhubpro.brain.memory

/**
 * User-facing data controls (list / delete / reset / export / stats) as one method-name dispatcher, so the
 * existing bridge handler only needs a few `when` branches that call [handle]. Every reply is a JSON string.
 *
 * Methods: memoryStats, memoryList{kind,limit,offset}, memoryDelete{kind,id}, memoryReset{confirm=true},
 * memoryExport. kind is one of example | glossary | pref | cache | audit | history. For pref the id is "scope|key".
 * Typed-request learning: memorySetLearning{enabled} -> {ok, learningEnabled}; memoryPhrases{limit,offset};
 * memoryPhraseDelete{id}; memoryPhrasesReset{confirm=true}; memoryDismissRequest{scope}. Audit rows have no id and are read-only.
 * UI wording must stay plain ("What the app remembered about your printing"); it never says AI.
 */
class MemoryDataApi(private val store: LearningStore, private val phrases: PhraseLearning? = null) {

    fun handles(method: String): Boolean = method in METHODS

    suspend fun handle(method: String, args: Map<String, Any?>): String = try {
        when (method) {
            "memoryStats" -> {
                val s = store.stats()
                MiniJson.obj(
                    "ok" to "true", "examples" to MiniJson.num(s.examples), "glossary" to MiniJson.num(s.glossary),
                    "prefs" to MiniJson.num(s.prefs), "pastPrints" to MiniJson.num(s.pastPrints), "cache" to MiniJson.num(s.cache), "audit" to MiniJson.num(s.audit),
                    "approxBytes" to MiniJson.num(s.approxBytes),
                    "learningEnabled" to MiniJson.bool(phrases?.enabled() ?: false),
                    "phrases" to MiniJson.num(phrases?.count() ?: 0)
                )
            }
            "memoryList" -> list(args)
            "memoryDelete" -> {
                val kind = kindOf(args["kind"])
                val id = args["id"] as? String
                if (kind == null || id.isNullOrEmpty()) err("bad_args")
                else MiniJson.obj("ok" to "true", "deleted" to MiniJson.bool(store.delete(kind, id)))
            }
            "memoryReset" -> if (args["confirm"] == true) { phrases?.reset(); store.reset(); MiniJson.obj("ok" to "true") } else err("confirm_required")
            "memorySetLearning" -> {
                val on = args["enabled"] as? Boolean
                if (phrases == null || on == null) err("bad_args")
                else { phrases.setEnabled(on); MiniJson.obj("ok" to "true", "learningEnabled" to MiniJson.bool(phrases.enabled())) }
            }
            "memoryPhrases" -> if (phrases == null) err("unavailable") else {
                val limit = (args["limit"] as? Number)?.toInt() ?: 50
                val offset = (args["offset"] as? Number)?.toInt() ?: 0
                val items = phrases.list(limit, offset).map {
                    MiniJson.obj(
                        "id" to MiniJson.str(it.id), "phrase" to MiniJson.str(it.phrase),
                        "settings" to MiniJson.obj(*it.settings.map { (k, v) -> k to MiniJson.str(v) }.toTypedArray()),
                        "count" to MiniJson.num(it.count), "createdAt" to MiniJson.num(it.createdAt)
                    )
                }
                MiniJson.obj("ok" to "true", "items" to MiniJson.arr(items))
            }
            "memoryPhraseDelete" -> {
                val id = args["id"] as? String
                if (phrases == null || id.isNullOrEmpty()) err("bad_args")
                else MiniJson.obj("ok" to "true", "deleted" to MiniJson.bool(phrases.delete(id)))
            }
            "memoryPhrasesReset" -> if (phrases != null && args["confirm"] == true) { phrases.reset(); MiniJson.obj("ok" to "true") } else err("confirm_required")
            "memoryDismissRequest" -> {
                val scope = args["scope"] as? String
                if (phrases == null || scope.isNullOrEmpty() || scope.length > 128) err("bad_args")
                else { phrases.dismiss(scope); MiniJson.obj("ok" to "true") }
            }
            "memoryExport" -> MiniJson.obj("ok" to "true", "data" to store.exportJson())
            else -> err("unknown_method")
        }
    } catch (e: Exception) {
        err("failed")
    }

    private suspend fun list(args: Map<String, Any?>): String {
        val kind = kindOf(args["kind"]) ?: return err("bad_args")
        val limit = (args["limit"] as? Number)?.toInt() ?: 50
        val offset = (args["offset"] as? Number)?.toInt() ?: 0
        val items = when (kind) {
            MemoryKind.EXAMPLE -> store.listExamples(limit, offset).map {
                MiniJson.obj(
                    "id" to MiniJson.str(it.id), "task" to MiniJson.str(it.task), "input" to MiniJson.str(it.inputText),
                    "output" to MiniJson.str(it.outputJson), "createdAt" to MiniJson.num(it.createdAt)
                )
            }
            MemoryKind.GLOSSARY -> store.listGlossary(limit, offset).map {
                MiniJson.obj("id" to MiniJson.str(it.id), "term" to MiniJson.str(it.term), "canonical" to MiniJson.str(it.canonical))
            }
            MemoryKind.PREF -> store.listPrefs(limit, offset).map {
                MiniJson.obj(
                    "id" to MiniJson.str(it.scope + "|" + it.prefKey), "key" to MiniJson.str(it.prefKey),
                    "value" to MiniJson.str(it.prefValue), "count" to MiniJson.num(it.count)
                )
            }
            MemoryKind.AUDIT -> store.listAudit(limit, offset).map {
                MiniJson.obj(
                    "ts" to MiniJson.num(it.ts), "event" to MiniJson.str(it.event),
                    "task" to MiniJson.str(it.task), "code" to MiniJson.str(it.code)
                )
            }
            MemoryKind.HISTORY -> store.listHistory(limit, offset).map {
                MiniJson.obj(
                    "id" to MiniJson.str(it.id.toString()), "printerId" to MiniJson.str(it.printerId),
                    "paper" to MiniJson.str(it.paper), "color" to MiniJson.str(it.color), "duplex" to MiniJson.str(it.duplex),
                    "quality" to MiniJson.str(it.quality), "paperSource" to MiniJson.str(it.paperSource),
                    "copies" to MiniJson.num(it.copies), "ts" to MiniJson.num(it.ts)
                )
            }
            MemoryKind.CACHE -> emptyList()
        }
        return MiniJson.obj("ok" to "true", "items" to MiniJson.arr(items))
    }

    private fun kindOf(v: Any?): MemoryKind? = when ((v as? String)?.lowercase()) {
        "example" -> MemoryKind.EXAMPLE
        "glossary" -> MemoryKind.GLOSSARY
        "pref" -> MemoryKind.PREF
        "cache" -> MemoryKind.CACHE
        "audit" -> MemoryKind.AUDIT
        "history" -> MemoryKind.HISTORY
        else -> null
    }

    private fun err(code: String) = MiniJson.obj("ok" to "false", "error" to MiniJson.str(code))

    companion object {
        val METHODS = setOf(
            "memoryStats", "memoryList", "memoryDelete", "memoryReset", "memoryExport",
            "memorySetLearning", "memoryPhrases", "memoryPhraseDelete", "memoryPhrasesReset", "memoryDismissRequest"
        )
    }
}
