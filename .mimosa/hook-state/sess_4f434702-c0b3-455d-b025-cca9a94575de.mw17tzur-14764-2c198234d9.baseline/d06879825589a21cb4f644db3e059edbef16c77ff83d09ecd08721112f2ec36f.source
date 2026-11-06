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

class GeminiAiProvider : AiProvider {
    override val id: String = "gemini"
    private val candidateModels = listOf("gemini-2.5-flash", "gemini-2.5-flash-lite-preview-06-17")

    override suspend fun healthCheck(apiKey: String, timeoutMs: Int, traceId: String): AiProviderHealth {
        val started = System.currentTimeMillis()
        return withContext(Dispatchers.IO) {
            runCatching {
                val result = complete(
                    apiKey = apiKey,
                    prompt = "Respond with exactly the word OK.",
                    timeoutMs = timeoutMs,
                    traceId = traceId,
                    responseMode = AiResponseMode.TEXT
                )
                AiProviderHealth(
                    ok = result.ok,
                    statusCode = result.statusCode,
                    latencyMs = System.currentTimeMillis() - started,
                    message = if (result.ok) "Provider reachable" else result.errorMessage
                )
            }.getOrElse { error ->
                DiagnosticsEngine.log(traceId, "ai-provider", "gemini health check failed", mapOf("error" to (error.message ?: error.javaClass.simpleName)))
                AiProviderHealth(false, -1, System.currentTimeMillis() - started, error.message ?: error.javaClass.simpleName)
            }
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
            var lastFailure = AiProviderCompletion(false, -1, 0, "", "No model candidates configured")
            for (model in candidateModels) {
                val completion = runCatching {
                    val connection = openConnection(apiKey = apiKey, model = model, timeoutMs = timeoutMs)
                    val payload = buildPayload(prompt = prompt, responseMode = responseMode)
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
                    DiagnosticsEngine.log(traceId, "ai-provider", "gemini completion failed", mapOf("model" to model, "error" to (error.message ?: error.javaClass.simpleName)))
                    AiProviderCompletion(false, -1, System.currentTimeMillis() - started, "", error.message ?: error.javaClass.simpleName)
                }
                if (completion.ok) return@withContext completion
                lastFailure = completion
            }
            lastFailure
        }
    }

    private fun openConnection(apiKey: String, model: String, timeoutMs: Int): HttpURLConnection {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs.coerceIn(1500, 30000)
            readTimeout = timeoutMs.coerceIn(1500, 30000)
            doOutput = true
            setRequestProperty("x-goog-api-key", apiKey)
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
    }

    private fun buildPayload(prompt: String, responseMode: AiResponseMode): JSONObject {
        val systemInstruction = if (responseMode == AiResponseMode.JSON) {
            "You are a printing diagnostics assistant inside TolbaPrint. Return strict JSON only."
        } else {
            "You are a bounded printer assistant inside TolbaPrint. Stay inside the app domain."
        }
        return JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", systemInstruction))
                )
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", prompt))
                    )
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", if (responseMode == AiResponseMode.JSON) 0.2 else 0.35)
                    put("maxOutputTokens", if (responseMode == AiResponseMode.JSON) 900 else 700)
                    if (responseMode == AiResponseMode.JSON) put("responseMimeType", "application/json")
                }
            )
        }
    }

    private fun readBody(connection: HttpURLConnection): String {
        val stream = runCatching { connection.inputStream }.getOrElse { connection.errorStream ?: return "" }
        return BufferedInputStream(stream).use { input -> input.readBytes().toString(Charsets.UTF_8) }
    }

    private fun parseErrorMessage(raw: String, status: Int): String {
        val json = runCatching { JSONObject(raw) }.getOrNull()
        val message = json?.optJSONObject("error")?.optString("message").orEmpty().ifBlank { json?.optString("message").orEmpty() }
        return if (message.isNotBlank()) message else if (raw.isBlank()) "HTTP $status" else raw.take(280)
    }

    private fun extractText(raw: String): String {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return raw
        val candidates = root.optJSONArray("candidates") ?: return raw
        if (candidates.length() == 0) return raw
        val first = candidates.optJSONObject(0) ?: return raw
        val content = first.optJSONObject("content") ?: return raw
        val parts = content.optJSONArray("parts") ?: return raw
        val text = buildString {
            for (index in 0 until parts.length()) {
                val part = parts.optJSONObject(index) ?: continue
                val value = part.optString("text")
                if (value.isNotBlank()) appendLine(value)
            }
        }.trim()
        return text.ifBlank { raw }
    }
}
