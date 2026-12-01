package com.mtolba.printerhubpro.brain.local

import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.FaultCode
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.LocalText
import com.mtolba.printerhubpro.brain.LocalTextRequest
import com.mtolba.printerhubpro.brain.PastPrint
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.brain.facts
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Host eval of the PRODUCT prompts (suite v2). Skipped unless the environment variable LLAMA_SERVER_URL points
 * at a llama.cpp `llama-server` running the shipped GGUF (Jais-3-0.9B-Q4_K_M, llama.cpp b11454 or newer).
 *
 * It does not use its own prompts: it calls BrainTaskCodec.encode/decode and LocalTextInterpreter (the real
 * code, real grammars, real strict decoding), sends each LocalTask prompt and grammar to the server, and writes
 * app/build/ai-eval/model_predictions.jsonl as {"id","output","latency_ms"} for `score.py --suite v2 --pred`.
 * An abstain, a rejected answer or a transport error is written with an empty output (counts as wrong).
 * T3 rows (OCR text to a document label) have no product path, so they are written empty and the scorer
 * is run with --drop-task T3.
 * Latency here is a workstation number, not a phone number: the 4 s gate needs the phone.
 */
class EvalProductPromptsTest {
    private val tsv = File("../tools/ai-eval/eval_v2_requests.tsv")

    private class HttpInference(val base: String) : LocalInference {
        override suspend fun infer(task: LocalTask): LocalOutcome {
            val body = "{\"prompt\":" + js(task.prompt) + ",\"grammar\":" + js(task.grammar) +
                ",\"n_predict\":" + task.maxNewTokens + ",\"temperature\":0,\"cache_prompt\":false,\"seed\":7}"
            return try {
                val c = URL(base.trimEnd('/') + "/completion").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true
                c.connectTimeout = 10_000; c.readTimeout = 60_000
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val resp = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                val text = field(resp, "content") ?: return LocalOutcome.Error("no content")
                val stopLimit = resp.contains("\"stopped_limit\":true")
                LocalOutcome.Output(text, !stopLimit, InferMetrics(0, 0, 0, 0, if (stopLimit) StopReason.MAX_TOKENS else StopReason.EOG))
            } catch (e: Exception) {
                LocalOutcome.Error(e.javaClass.simpleName)
            }
        }
    }

    private fun choice(csv: String): SettingsChoice {
        val p = csv.split(',')
        return SettingsChoice(
            PaperSize.valueOf(p[0]), ColorMode.valueOf(p[1]), DuplexMode.valueOf(p[2]),
            PrintQuality.valueOf(p[3]), PaperSource.valueOf(p[4])
        )
    }

    private fun history(text: String): List<PastPrint> =
        if (text.isBlank()) emptyList() else text.split(';').mapIndexed { i, e ->
            val p = e.split(',')
            PastPrint("P1", DocKind.valueOf(p[0]), choice(p.drop(1).joinToString(",")), 1000L + i, true)
        }

    @Test fun writesModelPredictionsForSuiteV2() {
        val url = System.getenv("LLAMA_SERVER_URL")
        assumeTrue("LLAMA_SERVER_URL not set", !url.isNullOrBlank())
        assumeTrue("missing ${tsv.absolutePath}", tsv.exists())
        val infer = HttpInference(url!!)
        val codec = BrainTaskCodec()
        val reader = LocalTextInterpreter(infer)
        val current = choice("A4,AUTO,AUTO,NORMAL,AUTO")
        val out = StringBuilder()
        for (line in tsv.readLines().filter { it.isNotBlank() }) {
            val c = line.split('\t')
            val id = c[0].toInt()
            val t0 = System.nanoTime()
            val output = runBlocking {
                when (c[1]) {
                    "T2" -> {
                        val req = LocalTextRequest(facts(id = "P1"), DocFacts(FileFormat.PDF, 3, 1), current, LocalText.request(c[2]))
                        val s = reader.interpret(req)?.suggestion
                        if (s == null) "" else "duplex=${s.duplexMode.name};color=${s.colorMode.name};quality=${s.quality.name}"
                    }
                    "T3" -> ""
                    "S1" -> {
                        val req = BrainRequest.SuggestSettings(
                            facts(id = "P1"),
                            DocFacts(FileFormat.valueOf(c[2]), c[3].toInt(), c[4].toInt(), if (c[5] == "NONE") null else DocKind.valueOf(c[5])),
                            history(c[7]), choice(c[6])
                        )
                        val s = (decide(codec, infer, req) as? BrainResult.Settings)?.suggestion
                        if (s == null) "" else "paperSize=${s.paperSize.name};colorMode=${s.colorMode.name};duplexMode=${s.duplexMode.name};" +
                            "quality=${s.quality.name};paperSource=${s.paperSource.name}"
                    }
                    "S2" -> {
                        val req = BrainRequest.ExplainFault(FaultCode.valueOf(c[2]), facts(id = "P1"))
                        (decide(codec, infer, req) as? BrainResult.Fault)?.actions?.firstOrNull()?.name ?: ""
                    }
                    else -> error("unknown task ${c[1]}")
                }
            }
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            out.append("{\"id\": ").append(id).append(", \"output\": ").append(js(output))
                .append(", \"latency_ms\": ").append(String.format(java.util.Locale.ROOT, "%.1f", ms)).append("}\n")
        }
        val dest = File("build/ai-eval/model_predictions.jsonl")
        dest.parentFile.mkdirs()
        dest.writeText(out.toString())
    }

    private suspend fun decide(codec: BrainTaskCodec, infer: LocalInference, req: BrainRequest): BrainResult? {
        val task = codec.encode(req, emptyList()) ?: return null
        val o = infer.infer(task) as? LocalOutcome.Output ?: return null
        return if (o.complete) codec.decode(req, o.text) else null
    }

    companion object {
        fun js(s: String): String {
            val sb = StringBuilder("\"")
            for (ch in s) when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                ch.code < 0x20 -> sb.append(String.format("\\u%04x", ch.code))
                else -> sb.append(ch)
            }
            return sb.append('"').toString()
        }

        /** The string value of a top-level JSON key in a small response; null if absent. */
        fun field(json: String, key: String): String? {
            val i = json.indexOf("\"$key\":\"")
            if (i < 0) return null
            val sb = StringBuilder()
            var p = i + key.length + 4
            while (p < json.length) {
                val ch = json[p]
                if (ch == '"') return sb.toString()
                if (ch == '\\' && p + 1 < json.length) {
                    p++
                    when (val e = json[p]) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                        'u' -> { sb.append(json.substring(p + 1, p + 5).toInt(16).toChar()); p += 4 }
                        else -> sb.append(e)
                    }
                } else sb.append(ch)
                p++
            }
            return null
        }
    }
}
