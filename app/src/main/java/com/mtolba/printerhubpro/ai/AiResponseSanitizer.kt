package com.mtolba.printerhubpro.ai

import org.json.JSONArray
import org.json.JSONObject

class AiResponseSanitizer {

    fun explain(
        raw: String,
        providerId: String,
        traceId: String,
        latencyMs: Long
    ): AiExplainResponse {
        val json = parseToJson(raw)
        val summary = json?.optString("summary").orEmpty().ifBlank {
            raw.lines().firstOrNull()?.trim().orEmpty().ifBlank { "No summary provided by AI." }
        }
        val confirmed = parseFacts(json?.optJSONArray("confirmedFacts"), AiFactClass.CONFIRMED)
        val inferred = parseFacts(json?.optJSONArray("inferredPossibilities"), AiFactClass.INFERRED)
        val unknowns = parseList(json?.optJSONArray("unknowns")).ifEmpty {
            listOf("Provider did not list unknowns explicitly.")
        }
        val recommendations = parseList(json?.optJSONArray("recommendations"))
            .ifEmpty { fallbackRecommendations(confirmed, inferred, unknowns) }
            .take(6)
        val caution = json?.optString("caution").orEmpty().ifBlank {
            "AI output is advisory only; protocol-derived telemetry remains authoritative."
        }

        return AiExplainResponse(
            summary = summary.take(420),
            confirmedFacts = confirmed.take(12),
            inferredPossibilities = inferred.take(12),
            unknowns = unknowns.take(12),
            recommendations = recommendations,
            caution = caution.take(260),
            providerId = providerId,
            traceId = traceId,
            latencyMs = latencyMs
        )
    }

    fun suggest(
        raw: String,
        providerId: String,
        traceId: String,
        latencyMs: Long
    ): AiSuggestResponse {
        val json = parseToJson(raw)
        val recommendations = parseList(json?.optJSONArray("recommendations"))
            .ifEmpty { parseList(json?.optJSONArray("suggestions")) }
            .ifEmpty { raw.lines().map { it.trim() }.filter { it.isNotBlank() } }
            .take(8)
        return AiSuggestResponse(
            recommendations = recommendations,
            providerId = providerId,
            traceId = traceId,
            latencyMs = latencyMs
        )
    }

    fun troubleshoot(
        raw: String,
        providerId: String,
        traceId: String,
        latencyMs: Long
    ): AiTroubleshootResponse {
        val json = parseToJson(raw)
        val hypotheses = parseList(json?.optJSONArray("primaryCauseHypotheses"))
            .ifEmpty { parseList(json?.optJSONArray("hypotheses")) }
            .take(8)
        val checks = parseList(json?.optJSONArray("safeChecks"))
            .ifEmpty { parseList(json?.optJSONArray("checks")) }
            .take(8)
        val actions = parseList(json?.optJSONArray("nextActions"))
            .ifEmpty { parseList(json?.optJSONArray("actions")) }
            .ifEmpty { parseList(json?.optJSONArray("recommendations")) }
            .take(10)
        return AiTroubleshootResponse(
            primaryCauseHypotheses = hypotheses,
            safeChecks = checks,
            nextActions = actions,
            providerId = providerId,
            traceId = traceId,
            latencyMs = latencyMs
        )
    }

    fun chat(
        raw: String,
        providerId: String,
        traceId: String,
        latencyMs: Long
    ): AiChatResponse {
        val normalized = raw.trim().removePrefix("```").removeSuffix("```").trim()
        return AiChatResponse(
            answer = normalized.ifBlank { "لم يتم إرجاع إجابة من مزود الذكاء الاصطناعي." }.take(2400),
            providerId = providerId,
            traceId = traceId,
            latencyMs = latencyMs
        )
    }

    private fun parseToJson(raw: String): JSONObject? {
        val direct = runCatching { JSONObject(raw) }.getOrNull()
        if (direct != null) return direct
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
        }
        return null
    }

    private fun parseFacts(array: JSONArray?, classification: AiFactClass): List<AiFact> {
        if (array == null) return emptyList()
        val items = mutableListOf<AiFact>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            val key = obj.optString("key").ifBlank { obj.optString("name") }.trim()
            val value = obj.optString("value").trim()
            val source = obj.optString("source").ifBlank { "ai-inference" }.trim()
            if (key.isBlank() || value.isBlank()) continue
            items += AiFact(
                key = key.take(120),
                value = value.take(220),
                classification = classification,
                source = source.take(120)
            )
        }
        return items
    }

    private fun parseList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val value = array.optString(index).trim()
                if (value.isNotBlank()) add(value.take(260))
            }
        }
    }

    private fun fallbackRecommendations(
        confirmed: List<AiFact>,
        inferred: List<AiFact>,
        unknowns: List<String>
    ): List<String> {
        val output = mutableListOf<String>()
        if (unknowns.isNotEmpty()) {
            output += "Run a fresh diagnostics scan to replace unknown fields with protocol-derived facts."
        }
        if (inferred.isNotEmpty()) {
            output += "Validate inferred items using IPP/SNMP diagnostics before changing production settings."
        }
        if (confirmed.isNotEmpty()) {
            output += "Prefer settings that align with confirmed capabilities and tray/paper states."
        }
        if (output.isEmpty()) {
            output += "No safe recommendation available; gather more diagnostics."
        }
        return output
    }
}
