package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Eval bridge for tools/ai-eval (suite v2). Reads eval_v2_requests.tsv, builds REAL BrainRequests and
 * LocalTextRequests, runs the product RulesProvider and RulesTextInterpreter, and writes
 * app/build/ai-eval/rules_predictions.jsonl as {"id", "output"} rows for `score.py --suite v2 --rules`.
 * An abstain or a rejected row is written with an empty output, which the scorer counts as wrong.
 * The model side is produced separately by tools/ai-eval/run_llama_eval.py from the same TSV and request text.
 */
class EvalRulesPredictionsTest {
    private val tsv = File("../tools/ai-eval/eval_v2_requests.tsv")
    private val rules = RulesProvider()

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

    private fun settingsOut(r: BrainResult?): String {
        val s = (r as? BrainResult.Settings)?.suggestion ?: return ""
        return "paperSize=${s.paperSize.name};colorMode=${s.colorMode.name};duplexMode=${s.duplexMode.name};" +
            "quality=${s.quality.name};paperSource=${s.paperSource.name}"
    }

    private fun textOut(r: BrainResult.Settings): String {
        val s = r.suggestion
        return "duplex=${s.duplexMode.name};color=${s.colorMode.name};quality=${s.quality.name}"
    }

    private fun jsonString(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    @Test fun writesRulesPredictionsForSuiteV2() {
        assertTrue("missing ${tsv.absolutePath}", tsv.exists())
        val current = choice("A4,AUTO,AUTO,NORMAL,AUTO")
        val out = StringBuilder()
        var rows = 0
        for (line in tsv.readLines().filter { it.isNotBlank() }) {
            val c = line.split('\t')
            val id = c[0].toInt()
            val output = when (c[1]) {
                "T2" -> {
                    val req = LocalTextRequest(facts(id = "P1"), DocFacts(FileFormat.PDF, 3, 1), current, LocalText.request(c[2]))
                    textOut(RulesTextInterpreter.interpret(req))
                }
                "T3" -> "" // RulesProvider has no text classifier: abstain
                "S1" -> {
                    val req = BrainRequest.SuggestSettings(
                        facts(id = "P1"),
                        DocFacts(FileFormat.valueOf(c[2]), c[3].toInt(), c[4].toInt(), if (c[5] == "NONE") null else DocKind.valueOf(c[5])),
                        history(c[7]), choice(c[6])
                    )
                    settingsOut(runBlocking { rules.decide(req) })
                }
                "S2" -> {
                    val r = runBlocking { rules.decide(BrainRequest.ExplainFault(FaultCode.valueOf(c[2]), facts(id = "P1"))) }
                    (r as? BrainResult.Fault)?.actions?.firstOrNull()?.name ?: ""
                }
                else -> error("unknown task ${c[1]}")
            }
            out.append("{\"id\": ").append(id).append(", \"output\": ").append(jsonString(output)).append("}\n")
            rows++
        }
        assertEquals(100, rows)
        val dest = File("build/ai-eval/rules_predictions.jsonl")
        dest.parentFile.mkdirs()
        dest.writeText(out.toString())
    }
}
