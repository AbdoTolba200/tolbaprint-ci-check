package com.mtolba.printerhubpro.ai

import org.json.JSONObject

class AiPromptBuilder {

    fun explain(request: AiExplainRequest): String {
        return buildJsonPrompt(
            task = "Explain printer state and reliability with strict truth boundaries.",
            input = request.toJson()
        )
    }

    fun suggest(request: AiSuggestRequest): String {
        return buildJsonPrompt(
            task = "Suggest safe print settings from structured capabilities and status.",
            input = request.toJson()
        )
    }

    fun troubleshoot(request: AiTroubleshootRequest): String {
        return buildJsonPrompt(
            task = "Troubleshoot printer issues using diagnostics and recent job outcomes.",
            input = request.toJson()
        )
    }

    fun chat(request: AiChatRequest): String {
        return buildString {
            appendLine("You are the in-app TolbaPrint assistant.")
            appendLine("You must stay inside the scope of TolbaPrint: printers, discovery, setup, protocols, local web console, job flow, diagnostics, and safe print recommendations.")
            appendLine("Do not answer unrelated general knowledge questions.")
            appendLine("If the answer needs facts not present in the snapshots below, say that the current TolbaPrint data does not confirm it yet.")
            appendLine()
            appendLine("Conversation snapshot:")
            appendLine(request.toJson().toString())
            appendLine()
            appendLine("Answer the user's latest message clearly in Arabic.")
        }
    }

    private fun buildJsonPrompt(task: String, input: JSONObject): String {
        return buildString {
            appendLine("Task:")
            appendLine(task)
            appendLine()
            appendLine("Rules:")
            appendLine("1) Do not invent device facts.")
            appendLine("2) Treat structured data as authority; you are not source of truth.")
            appendLine("3) Separate facts into confirmedFacts, inferredPossibilities, and unknowns.")
            appendLine("4) If data is Unknown/NotReported/Unsupported, preserve it as unknown.")
            appendLine("5) Never claim document content was analyzed unless explicitly provided.")
            appendLine("6) Keep recommendations practical and non-destructive.")
            appendLine()
            appendLine("Return JSON with this shape:")
            appendLine(
                """{"summary":"...","confirmedFacts":[{"key":"...","value":"...","source":"..."}],"inferredPossibilities":[{"key":"...","value":"...","source":"..."}],"unknowns":["..."],"recommendations":["..."],"caution":"..."}"""
            )
            appendLine()
            appendLine("Structured input:")
            appendLine(input.toString())
        }
    }
}
