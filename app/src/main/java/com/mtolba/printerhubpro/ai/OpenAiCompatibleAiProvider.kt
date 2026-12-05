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

abstract class OpenAiCompatibleAiProvider(
    override val id: String,
    private val baseUrl: String,
    private val candidateModels: List<String>,
    private val authHeaderName: String = "Authorization",
    private val authHeaderValue: (String) -> String = { "Bearer $it" },
    private val extraHeaders: Map<String, String> = emptyMap(),
    private val defaultSystemPrompt: String = listOf(
        "You are a bounded printer assistant inside TolbaPrint.",
        "Answer in the language the user wrote in.",
        "When the answer is in Arabic, write Arabic prose and keep every Latin product name, IP address,",
        "version string or JSON fragment separated from the sentence: put it on its own line, or after a",
        "colon at the end of the line. Never paste raw JSON into the middle of an Arabic sentence;",
        "present the values as short labelled lines instead.",
        "Use the same digit style the user used, and never emit bidi control characters."
    ).joinToString(" ")
) : AiProvider {

    override suspend fun healthCheck(apiKey: String, timeoutMs: Int, traceId: String): AiProviderHealth {
        val started = System.currentTimeMillis()
        return withContext(Dispatchers.IO) {
            runCatching {
                val connection = openConnection(
                    method = "GET",
                    url = "${baseUrl.trimEnd { it == '/' }}/models",
                    apiKey = apiKey,
                    timeoutMs = timeoutMs
                )
                val status = connection.responseCode
                // The body is drained so the connection can be closed cleanly, but it is never
                // shown or logged: some providers echo part of the key in an error body.
                readBody(connection)
                connection.disconnect()
                AiProviderHealth(
                    ok = status in 200..299,
                    statusCode = status,
                    latencyMs = System.currentTimeMillis() - started,
                    message = if (status in 200..299) "Provider reachable" else AiProviderErrors.messageFor(status)
                )
            }.getOrElse { error ->
                DiagnosticsEngine.log(
                    traceId = traceId,
                    layer = "ai-provider",
                    message = "$id health check failed",
                    data = mapOf("error" to (error.message ?: error.javaClass.simpleName))
                )
                AiProviderHealth(
                    ok = false,
                    statusCode = -1,
                    latencyMs = System.currentTimeMillis() - started,
                    message = error.message ?: error.javaClass.simpleName
                )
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
            var lastFailure = AiProviderCompletion(
                ok = false,
                statusCode = -1,
                latencyMs = 0,
                content = "",
                errorMessage = "No model candidates configured"
            )
            for (model in candidateModels) {
                val completion = runCatching {
                    val connection = openConnection(
                        method = "POST",
                        url = "${baseUrl.trimEnd { it == '/' }}/chat/completions",
                        apiKey = apiKey,
                        timeoutMs = timeoutMs
                    )
                    val payload = buildPayload(model, prompt, responseMode)
                    BufferedOutputStream(connection.outputStream).use { out ->
                        out.write(payload.toString().toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    val status = connection.responseCode
                    val body = readBody(connection)
                    connection.disconnect()
                    if (status !in 200..299) {
                        AiProviderCompletion(
                            ok = false,
                            statusCode = status,
                            latencyMs = System.currentTimeMillis() - started,
                            content = "",
                            errorMessage = AiProviderErrors.messageFor(status)
                        )
                    } else {
                        val text = extractText(body)
                        AiProviderCompletion(
                            ok = text.isNotBlank(),
                            statusCode = status,
                            latencyMs = System.currentTimeMillis() - started,
                            content = text,
                            errorMessage = if (text.isBlank()) "Provider returned empty content" else ""
                        )
                    }
                }.getOrElse { error ->
                    DiagnosticsEngine.log(
                        traceId = traceId,
                        layer = "ai-provider",
                        message = "$id completion failed",
                        data = mapOf("model" to model, "error" to (error.message ?: error.javaClass.simpleName))
                    )
                    AiProviderCompletion(
                        ok = false,
                        statusCode = -1,
                        latencyMs = System.currentTimeMillis() - started,
                        content = "",
                        errorMessage = error.message ?: error.javaClass.simpleName
                    )
                }
                if (completion.ok) return@withContext completion
                lastFailure = completion
                if (completion.statusCode !in listOf(400, 404, 422)) break
            }
            lastFailure
        }
    }

    protected open fun buildPayload(model: String, prompt: String, responseMode: AiResponseMode): JSONObject {
        val systemText = if (responseMode == AiResponseMode.JSON) {
            "You are a printing diagnostics assistant inside TolbaPrint. Return strict JSON only."
        } else {
            defaultSystemPrompt
        }
        return JSONObject().apply {
            put("model", model)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemText))
                    put(JSONObject().put("role", "user").put("content", prompt))
                }
            )
            put("temperature", if (responseMode == AiResponseMode.JSON) 0.2 else 0.35)
            put("max_tokens", if (responseMode == AiResponseMode.JSON) 900 else 700)
            if (responseMode == AiResponseMode.JSON) {
                put("response_format", JSONObject().put("type", "json_object"))
            }
        }
    }

    protected fun openConnection(method: String, url: String, apiKey: String, timeoutMs: Int): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = timeoutMs.coerceIn(1500, 30_000)
        connection.readTimeout = timeoutMs.coerceIn(1500, 30_000)
        connection.setRequestProperty(authHeaderName, authHeaderValue(apiKey))
        connection.setRequestProperty("Accept", "application/json")
        extraHeaders.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        if (method.equals("POST", true)) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
        }
        return connection
    }

    protected fun readBody(connection: HttpURLConnection): String {
        val stream = runCatching { connection.inputStream }.getOrElse {
            connection.errorStream ?: return ""
        }
        return BufferedInputStream(stream).use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
    }

    protected fun extractText(raw: String): String {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return raw
        val choices = root.optJSONArray("choices") ?: return raw
        if (choices.length() == 0) return raw
        val first = choices.optJSONObject(0) ?: return raw
        val message = first.optJSONObject("message") ?: return raw
        val content = message.opt("content")
        return when (content) {
            is String -> content
            is JSONArray -> buildString {
                for (index in 0 until content.length()) {
                    val part = content.opt(index)
                    when (part) {
                        is JSONObject -> {
                            val text = part.optString("text").ifBlank { part.optString("content") }
                            if (text.isNotBlank()) appendLine(text)
                        }
                        is String -> if (part.isNotBlank()) appendLine(part)
                    }
                }
            }.trim().ifBlank { raw }
            else -> raw
        }
    }
}
