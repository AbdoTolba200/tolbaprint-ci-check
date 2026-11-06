package com.mtolba.printerhubpro.ai

import com.mtolba.printerhubpro.core.DiagnosticsEngine
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class AnthropicAiProvider(
    private val baseUrl: String = "https://api.anthropic.com"
) : AiProvider {

    override val id: String = "claude"
    private val candidateModels = listOf(
        "claude-sonnet-4-5",
        "claude-3-7-sonnet-latest",
        "claude-3-5-sonnet-latest"
    )

    override suspend fun healthCheck(apiKey: String, timeoutMs: Int, traceId: String): AiProviderHealth {
        val started = System.currentTimeMillis()
        return withContext(Dispatchers.IO) {
            var last = AiProviderHealth(false, -1, 0, "Claude provider unavailable")
            for (model in candidateModels) {
                val probe = runCatching {
                    val connection = openConnection(apiKey, timeoutMs)
                    val payload = JSONObject().apply {
                        put("model", model)
                        put("max_tokens", 12)
                        put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
                    }
                    BufferedOutputStream(connection.outputStream).use { out ->
                        out.write(payload.toString().toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    val status = connection.responseCode
                    val body = readBody(connection)
                    connection.disconnect()
                    AiProviderHealth(
                        ok = status in 200..299,
                        statusCode = status,
                        latencyMs = System.currentTimeMillis() - started,
                        message = if (status in 200..299) "Provider reachable" else parseErrorMessage(body, status)
                    )
                }.getOrElse { error ->
                    DiagnosticsEngine.log(traceId, "ai-provider", "Claude health check failed", mapOf("error" to (error.message ?: error.javaClass.simpleName), "model" to model))
                    AiProviderHealth(false, -1, System.currentTimeMillis() - started, error.message ?: error.javaClass.simpleName)
                }
                if (probe.ok) return@withContext probe
                last = probe
                if (probe.statusCode !in listOf(400, 404, 422)) break
            }
            last
        }
    }

    override suspend fun complete(
        apiKey: String,
        prompt: String,
        timeoutMs: Int,
        traceId: String,
        responseMode: AiResponseMode
    ): AiProviderCompletion {
        val started = System.currentTimeMillis()
        return withContext(Dispatchers.IO) {
            var last = AiProviderCompletion(false, -1, 0, "", "Claude provider unavailable")
            for (model in candidateModels) {
                val completion = runCatching {
                    val connection = openConnection(apiKey, timeoutMs)
                    val payload = JSONObject().apply {
                        put("model", model)
                        put("max_tokens", if (responseMode == AiResponseMode.JSON) 900 else 700)
                        put(
                            "system",
                            if (responseMode == AiResponseMode.JSON)
                                "You are a bounded TolbaPrint assistant. Return strict JSON only."
                            else
                                "You are the in-app TolbaPrint assistant. Answer only about TolbaPrint printers, jobs, setup, diagnostics, and local web features."
                        )
                        put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                    }
                    BufferedOutputStream(connection.outputStream).use { out ->
                        out.write(payload.toString().toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    val status = connection.responseCode
                    val body = readBody(connection)
                    connection.disconnect()
                    if (status !in 200..299) {
                        AiProviderCompletion(false, status, System.currentTimeMillis() - started, "", parseErrorMessage(body, status))
                    } else {
                        val text = extractText(body)
                        AiProviderCompletion(text.isNotBlank(), status, System.currentTimeMillis() - started, text, if (text.isBlank()) "Provider returned empty content" else "")
                    }
                }.getOrElse { error ->
                    DiagnosticsEngine.log(traceId, "ai-provider", "Claude completion failed", mapOf("error" to (error.message ?: error.javaClass.simpleName), "model" to model))
                    AiProviderCompletion(false, -1, System.currentTimeMillis() - started, "", error.message ?: error.javaClass.simpleName)
                }
                if (completion.ok) return@withContext completion
                last = completion
                if (completion.statusCode !in listOf(400, 404, 422)) break
            }
            last
        }
    }

    private fun openConnection(apiKey: String, timeoutMs: Int): HttpURLConnection {
        val connection = URL("${baseUrl.trimEnd { it == '/' }}/v1/messages").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = timeoutMs.coerceIn(1500, 30_000)
        connection.readTimeout = timeoutMs.coerceIn(1500, 30_000)
        connection.doOutput = true
        connection.setRequestProperty("x-api-key", apiKey)
        connection.setRequestProperty("anthropic-version", "2023-06-01")
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/json")
        return connection
    }

    private fun readBody(connection: HttpURLConnection): String {
        val stream = runCatching { connection.inputStream }.getOrElse { connection.errorStream ?: return "" }
        return BufferedInputStream(stream).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun parseErrorMessage(raw: String, status: Int): String {
        val json = runCatching { JSONObject(raw) }.getOrNull()
        if (json != null) {
            val error = json.optJSONObject("error")
            val message = error?.optString("message").orEmpty().ifBlank { json.optString("message") }
            if (message.isNotBlank()) return message
        }
        return if (raw.isBlank()) "HTTP $status" else raw.take(280)
    }

    private fun extractText(raw: String): String {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return raw
        val content = json.optJSONArray("content") ?: return raw
        return buildString {
            for (index in 0 until content.length()) {
                val part = content.optJSONObject(index) ?: continue
                val text = part.optString("text")
                if (text.isNotBlank()) appendLine(text)
            }
        }.trim().ifBlank { raw }
    }
}
