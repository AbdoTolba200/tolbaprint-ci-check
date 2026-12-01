package com.mtolba.printerhubpro.brain.cloud

import com.mtolba.printerhubpro.brain.ActionKey
import com.mtolba.printerhubpro.brain.BrainMeta
import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality

/**
 * Turns the model's JSON text into a BrainResult with source CLOUD, or null when it does not fit
 * the task exactly. A model answer is untrusted text: only exact enum names are accepted, extra
 * keys are rejected, and values the model echoes (such as the fault) are taken from the request.
 * The router still passes the result through the print gate before anything is shown.
 */
fun interface CloudResultParser {
    fun parse(request: BrainRequest, jsonText: String): BrainResult?
}

object CloudAnswerParser : CloudResultParser {
    /** Lower than a confident rule answer on purpose: a cloud answer never beats 0.8 by itself. */
    const val CLOUD_CONFIDENCE = 0.75f

    override fun parse(request: BrainRequest, jsonText: String): BrainResult? {
        val obj = MiniJson.parseFlatObject(jsonText) ?: return null
        return when (request) {
            is BrainRequest.SuggestSettings -> settings(obj)
            is BrainRequest.ExplainFault -> fault(request, obj)
            is BrainRequest.ClassifyDocument -> classification(obj)
            is BrainRequest.NameScan -> null
        }
    }

    private fun meta(reason: ReasonKey) = BrainMeta(CLOUD_CONFIDENCE, BrainSource.CLOUD, reason)

    private fun settings(o: Map<String, Any>): BrainResult? {
        if (o.keys != setOf("paperSize", "colorMode", "duplexMode", "quality", "paperSource")) return null
        val choice = SettingsChoice(
            paperSize = enumOf<PaperSize>(o["paperSize"]) ?: return null,
            colorMode = enumOf<ColorMode>(o["colorMode"]) ?: return null,
            duplexMode = enumOf<DuplexMode>(o["duplexMode"]) ?: return null,
            quality = enumOf<PrintQuality>(o["quality"]) ?: return null,
            paperSource = enumOf<PaperSource>(o["paperSource"]) ?: return null
        )
        return BrainResult.Settings(choice, meta(ReasonKey.DOC_TYPE_DEFAULT))
    }

    private fun fault(request: BrainRequest.ExplainFault, o: Map<String, Any>): BrainResult? {
        if (o.keys != setOf("actions")) return null
        val raw = o["actions"] as? List<*> ?: return null
        val actions = raw.map { enumOf<ActionKey>(it) ?: return null }
        if (actions.isEmpty() || actions.size > 3 || actions.toSet().size != actions.size) return null
        return BrainResult.Fault(request.fault, actions, meta(ReasonKey.RULE))
    }

    private fun classification(o: Map<String, Any>): BrainResult? {
        if (o.keys != setOf("kind")) return null
        val kind = enumOf<DocKind>(o["kind"]) ?: return null
        return BrainResult.Classification(kind, meta(ReasonKey.RULE))
    }

    private inline fun <reified E : Enum<E>> enumOf(v: Any?): E? =
        (v as? String)?.let { s -> enumValues<E>().firstOrNull { it.name == s } }
}

/**
 * Smallest JSON reader that fits the answers we accept: one object whose values are strings or
 * lists of strings. Anything else (numbers, nesting, booleans, null, trailing text) returns null.
 */
internal object MiniJson {
    fun parseFlatObject(text: String): Map<String, Any>? = try {
        Reader(text.trim()).readObject()
    } catch (e: IllegalArgumentException) {
        null
    }

    private class Reader(private val s: String) {
        private var i = 0

        fun readObject(): Map<String, Any> {
            expect('{')
            val out = LinkedHashMap<String, Any>()
            skipWs()
            if (peek() == '}') bad()
            while (true) {
                skipWs()
                val key = readString()
                skipWs(); expect(':'); skipWs()
                if (out.containsKey(key)) bad()
                out[key] = if (peek() == '[') readList() else readString()
                skipWs()
                when (next()) {
                    ',' -> continue
                    '}' -> break
                    else -> bad()
                }
            }
            skipWs()
            if (i != s.length) bad()
            return out
        }

        private fun readList(): List<String> {
            expect('[')
            val out = ArrayList<String>()
            skipWs()
            if (peek() == ']') { i++; return out }
            while (true) {
                skipWs(); out += readString(); skipWs()
                when (next()) {
                    ',' -> continue
                    ']' -> break
                    else -> bad()
                }
                if (out.size > 16) bad()
            }
            return out
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                val c = next()
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> when (next()) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        else -> bad()
                    }
                    else -> { if (c.code < 0x20) bad(); sb.append(c) }
                }
                if (sb.length > 200) bad()
            }
        }

        private fun skipWs() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun peek(): Char = if (i < s.length) s[i] else bad()
        private fun next(): Char = if (i < s.length) s[i++] else bad()
        private fun expect(c: Char) { if (next() != c) bad() }
        private fun bad(): Nothing = throw IllegalArgumentException("json")
    }
}
