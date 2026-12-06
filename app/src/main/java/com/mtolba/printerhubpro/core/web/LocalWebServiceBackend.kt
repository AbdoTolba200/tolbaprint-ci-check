package com.mtolba.printerhubpro.core.web

import android.content.Context
import com.mtolba.printerhubpro.core.DiagnosticsEngine
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.carriedProtocolOrEmpty
import com.mtolba.printerhubpro.model.PrinterDevice
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

interface LocalWebBackendApi {
    suspend fun listPrinters(): List<PrinterDevice>
    suspend fun getPrinter(printerId: String): PrinterDevice?
    suspend fun listJobs(): List<PrintJob>
    suspend fun submitPrint(
        printerId: String,
        filePath: String,
        copies: Int,
        pageRange: String,
        traceId: String,
        /** Row 52.26: the settings this job chose; null keeps the printer preset as it is. */
        overrides: com.mtolba.printerhubpro.printing.PrintJobOverrides? = null
    ): Result<String>
    fun listFilesForWeb(): List<File>
    fun uploadTargetDir(): File
}

class LocalWebServiceBackend(
    private val context: Context,
    private val api: LocalWebBackendApi,
    private val guard: WebPairingGuard = WebPairingGuard()
) {

    data class Config(
        val host: String = "0.0.0.0",
        val port: Int = 18737,
        val enabled: Boolean = false,
        val requirePairing: Boolean = true,
        val pairingTtlMs: Long = 5 * 60 * 1000L,
        val sessionTtlMs: Long = 60 * 60 * 1000L
    )

    data class RuntimeState(
        val enabled: Boolean,
        val running: Boolean,
        val host: String,
        val port: Int,
        val pairingCode: String,
        val pairingExpiresAt: Long,
        val activeSessions: Int,
        val lastError: String
    )

    private val running = AtomicBoolean(false)
    private var workerPool: ExecutorService = Executors.newCachedThreadPool()
    private val random = SecureRandom()
    private val sessionTokens = ConcurrentHashMap<String, Long>()
    // S-4: rolling-window rate limiter for /api/pair/start, keyed by source address.
    private val pairingRotationTimestampsBySource = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private var config = Config()
    private var serverSocket: ServerSocket? = null
    private var serverThread: Thread? = null
    private var pairingCode: String = ""
    private var pairingExpiry: Long = 0L
    private var lastError: String = ""

    fun start(config: Config): RuntimeState {
        // The service never runs without pairing, whatever the stored setting says: a LAN-reachable
        // print and file endpoint with no auth is not an option this service offers.
        this.config = config.copy(requirePairing = true)
        if (!config.enabled) {
            return RuntimeState(
                enabled = false,
                running = false,
                host = config.host,
                port = config.port,
                pairingCode = "",
                pairingExpiresAt = 0L,
                activeSessions = 0,
                lastError = "Web service disabled by config"
            )
        }
        if (running.get()) {
            return state()
        }

        return runCatching {
            if (workerPool.isShutdown) {
                workerPool = Executors.newCachedThreadPool()
            }
            val socket = ServerSocket(config.port, 50, InetAddress.getByName(config.host))
            serverSocket = socket
            running.set(true)
            rotatePairingCode()
            serverThread = Thread {
                while (running.get()) {
                    try {
                        val client = socket.accept()
                        workerPool.execute { handleClient(client) }
                    } catch (error: Exception) {
                        if (running.get()) {
                            lastError = error.message ?: error.javaClass.simpleName
                        }
                    }
                }
            }.apply {
                isDaemon = true
                name = "TolbaPrintLocalWebService"
                start()
            }
            state()
        }.getOrElse { error ->
            running.set(false)
            lastError = error.message ?: error.javaClass.simpleName
            state()
        }
    }

    fun stop(): RuntimeState {
        running.set(false)
        runCatching { serverSocket?.close() }
        runCatching { serverThread?.interrupt() }
        runCatching { workerPool.shutdownNow() }
        serverSocket = null
        serverThread = null
        sessionTokens.clear()
        pairingRotationTimestampsBySource.clear()
        guard.clear()
        return state()
    }

    fun state(): RuntimeState {
        cleanupSessions()
        return RuntimeState(
            enabled = config.enabled,
            running = running.get(),
            host = config.host,
            port = config.port,
            pairingCode = pairingCode,
            pairingExpiresAt = pairingExpiry,
            activeSessions = sessionTokens.size,
            lastError = lastError
        )
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 10_000
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())

            val request = readRequest(input)
            if (request == null) {
                writeJson(output, 400, jsonError("bad_request", "Malformed HTTP request"))
                return
            }

            val traceId = "WEB_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
            DiagnosticsEngine.log(
                traceId,
                "web",
                "incoming request",
                mapOf("method" to request.method, "path" to request.path, "remote" to (client.inetAddress?.hostAddress ?: ""))
            )

            val response = route(request, traceId, client.inetAddress?.hostAddress.orEmpty())
            if (response.rawBody != null) {
                writeBody(
                    output = output,
                    status = response.status,
                    body = response.rawBody,
                    contentType = response.contentType,
                    headers = response.headers
                )
            } else {
                writeJson(
                    output = output,
                    status = response.status,
                    payload = response.payload ?: jsonError("empty_response", "Response payload is empty"),
                    headers = response.headers
                )
            }
        }
    }

    private fun route(request: HttpRequest, traceId: String, remoteAddress: String): HttpResponse {
        val path = request.path.substringBefore('?')

        return when {
            request.method == "GET" && (path == "/" || path == "/index.html") -> {
                fileOrAssetChainResponse(
                    flutterWebBuildFile("index.html"),
                    listOf("flutter_ui_web/index.html", "webconsole/index.html"),
                    "text/html; charset=utf-8"
                )
            }
            request.method == "GET" && path.startsWith("/web/") -> {
                val relative = path.removePrefix("/web/").trimStart('/')
                val contentType = when {
                    relative.endsWith(".css") -> "text/css; charset=utf-8"
                    relative.endsWith(".js") -> "application/javascript; charset=utf-8"
                    relative.endsWith(".png") -> "image/png"
                    relative.endsWith(".svg") -> "image/svg+xml"
                    relative.endsWith(".json") -> "application/json; charset=utf-8"
                    relative.endsWith(".wasm") -> "application/wasm"
                    relative.endsWith(".html") -> "text/html; charset=utf-8"
                    else -> "text/plain; charset=utf-8"
                }
                fileOrAssetChainResponse(
                    flutterWebBuildFile(relative),
                    listOf("flutter_ui_web/$relative", "webconsole/$relative"),
                    contentType
                )
            }
            request.method == "GET" && path == "/api/health" -> {
                HttpResponse(
                    200,
                    JSONObject().apply {
                        put("service", "TolbaPrint Local Web Service")
                        put("running", running.get())
                        put("enabled", config.enabled)
                        put("authRequired", config.requirePairing)
                        put("timestamp", System.currentTimeMillis())
                    }
                )
            }
            request.method == "GET" && path == "/api/web/state" -> {
                val state = state()
                HttpResponse(
                    200,
                    JSONObject().apply {
                        put("running", state.running)
                        put("enabled", state.enabled)
                        put("host", state.host)
                        put("port", state.port)
                        put("pairingRequired", config.requirePairing)
                        put("pairingExpiresAt", state.pairingExpiresAt)
                    }
                )
            }
            request.method == "GET" && path == "/api/overview" -> {
                val printers = runBlocking { api.listPrinters() }
                val jobs = runBlocking { api.listJobs() }
                HttpResponse(
                    200,
                    JSONObject().apply {
                        put("printersTotal", printers.size)
                        put("printersOnline", printers.count { it.onlineTruth.equals("ONLINE", true) || it.status.equals("ONLINE", true) })
                        put("jobsTotal", jobs.size)
                        put("jobsActive", jobs.count { !it.lifecycleState.equals("COMPLETED", true) && !it.lifecycleState.equals("FAILED", true) && !it.lifecycleState.equals("CANCELED", true) })
                        put("latestJobAt", jobs.maxOfOrNull { it.createdAt } ?: 0L)
                        put("web", JSONObject().apply {
                            val current = state()
                            put("running", current.running)
                            put("port", current.port)
                            put("pairingRequired", config.requirePairing)
                        })
                    }
                )
            }
            request.method == "POST" && path == "/api/pair/start" -> {
                // S-4 (spec §22 add): the pairing code is a SECRET that lives only
                // on this device. This endpoint used to rotate the code AND return
                // it to any LAN caller, which meant anyone who could reach the
                // service could pair themselves. Now every caller (authenticated or
                // not) only gets rotation metadata — the code is displayed on the
                // device's own Web Service settings screen (Flutter bridge
                // METHOD_GET_WEB_SERVICE_STATE). Rate-limited per source address to
                // stop denial-of-rotation abuse that would lock out the real user.
                if (!registerPairingRotation(remoteAddress)) {
                    HttpResponse(429, jsonError("rate_limited", "Too many pairing rotations; try again later"))
                } else if (!isAuthorized(request) && hasValidPendingCode()) {
                    // A code the user may be about to type is pending: an unpaired caller cannot replace it.
                    // The call still counts against the rate limit above.
                    HttpResponse(
                        200,
                        JSONObject().apply {
                            put("rotated", false)
                            put("expiresAt", pairingExpiry)
                            put("ttlMs", config.pairingTtlMs)
                        }
                    )
                } else {
                    rotatePairingCode()
                    HttpResponse(
                        200,
                        JSONObject().apply {
                            put("rotated", true)
                            put("expiresAt", pairingExpiry)
                            put("ttlMs", config.pairingTtlMs)
                        }
                    )
                }
            }
            request.method == "POST" && path == "/api/session" -> {
                val body = request.jsonBody
                val provided = body?.optString("pairingCode")?.trim().orEmpty()
                if (guard.isLockedOut(remoteAddress)) {
                    HttpResponse(429, jsonError("locked_out", "Too many wrong pairing codes; try again later"))
                } else if (!validatePairingCode(provided)) {
                    val outcome = guard.recordFailure(remoteAddress)
                    if (outcome.rotateCode) rotatePairingCode()
                    HttpResponse(401, jsonError("invalid_pairing", "Invalid or expired pairing code"))
                } else {
                    guard.recordSuccess(remoteAddress)
                    val token = issueSessionToken()
                    HttpResponse(
                        200,
                        JSONObject().apply {
                            put("token", token)
                            put("expiresAt", sessionTokens[token] ?: 0L)
                        }
                    )
                }
            }
            else -> {
                if (!isAuthorized(request)) {
                    return HttpResponse(401, jsonError("unauthorized", "Pairing/session token required"))
                }
                when {
                    request.method == "GET" && path == "/api/printers" -> {
                        val printers = runBlocking { api.listPrinters() }
                        HttpResponse(200, JSONObject().put("printers", JSONArray().apply { printers.forEach { put(it.toWebJson()) } }))
                    }
                    request.method == "GET" && path.matches(Regex("^/api/printers/[^/]+/status$")) -> {
                        val id = path.substringAfter("/api/printers/").substringBefore("/status")
                        val printer = runBlocking { api.getPrinter(id) }
                        if (printer == null) {
                            HttpResponse(404, jsonError("not_found", "Printer not found"))
                        } else {
                            HttpResponse(
                                200,
                                JSONObject().apply {
                                    put("printerId", printer.id)
                                    put("onlineTruth", printer.onlineTruth)
                                    put("reachabilityTruth", printer.reachabilityTruth)
                                    put("consumablesTruth", printer.consumablesTruth)
                                    put("trayTruth", printer.trayTruth)
                                    put("paperTruth", printer.paperTruth)
                                    put("errorTruth", printer.errorTruth)
                                    put("status", printer.status)
                                    put("tonerStatus", printer.tonerStatus)
                                    put("paperStatus", printer.paperStatus)
                                    put("trayStatusJson", printer.trayStatusJson)
                                }
                            )
                        }
                    }
                    request.method == "GET" && path.matches(Regex("^/api/printers/[^/]+/capabilities$")) -> {
                        val id = path.substringAfter("/api/printers/").substringBefore("/capabilities")
                        val printer = runBlocking { api.getPrinter(id) }
                        if (printer == null) {
                            HttpResponse(404, jsonError("not_found", "Printer not found"))
                        } else {
                            HttpResponse(
                                200,
                                JSONObject().apply {
                                    put("printerId", printer.id)
                                    put("capabilityTruth", printer.capabilityTruth)
                                    put("supportedPaperSources", printer.supportedPaperSources)
                                    put("supportedPaperSizes", printer.supportedPaperSizes)
                                    put("supportedQualities", printer.supportedQualities)
                                    put("supportedColorModes", printer.supportedColorModes)
                                    put("supportedDuplexModes", printer.supportedDuplexModes)
                                    put("supportedMediaTypes", printer.supportedMediaTypes)
                                    put("supportedResolutions", printer.supportedResolutions)
                                    put("capabilitiesJson", printer.capabilitiesJson)
                                }
                            )
                        }
                    }
                    request.method == "GET" && path.matches(Regex("^/api/printers/[^/]+/diagnostics$")) -> {
                        val id = path.substringAfter("/api/printers/").substringBefore("/diagnostics")
                        val printer = runBlocking { api.getPrinter(id) }
                        if (printer == null) {
                            HttpResponse(404, jsonError("not_found", "Printer not found"))
                        } else {
                            val diagnostics = runCatching { JSONObject(printer.diagnosticsJson) }
                                .getOrElse { JSONObject().put("raw", printer.diagnosticsJson) }
                            HttpResponse(
                                200,
                                JSONObject().apply {
                                    put("printerId", printer.id)
                                    put("endpoint", JSONObject().apply {
                                        put("host", printer.endpointHost)
                                        put("port", printer.endpointPort)
                                        put("path", printer.endpointPath)
                                        put("serviceType", printer.endpointServiceType)
                                        put("classification", printer.endpointClassification)
                                        put("reason", printer.endpointReason)
                                    })
                                    put("diagnostics", diagnostics)
                                    put("lastStatusDetails", printer.lastStatusDetails)
                                }
                            )
                        }
                    }
                    request.method == "GET" && path.matches(Regex("^/api/printers/[^/]+/snapshot$")) -> {
                        val id = path.substringAfter("/api/printers/").substringBefore("/snapshot")
                        val printer = runBlocking { api.getPrinter(id) }
                        if (printer == null) {
                            HttpResponse(404, jsonError("not_found", "Printer not found"))
                        } else {
                            HttpResponse(
                                200,
                                JSONObject().apply {
                                    put("printer", printer.toWebJson())
                                    put("identitySummary", listOf(printer.vendorProfile, printer.brandHint, printer.modelHint).filter { it.isNotBlank() }.joinToString(" | "))
                                    put("statusSummary", printer.lastStatusDetails)
                                    put("recommendedProtocol", when {
                                        printer.ippSupported -> "IPP"
                                        printer.rawSupported -> "RAW"
                                        printer.lpdSupported -> "LPD"
                                        else -> "AUTO"
                                    })
                                }
                            )
                        }
                    }
                    request.method == "GET" && path.startsWith("/api/printers/") -> {
                        val id = path.substringAfterLast('/')
                        val printer = runBlocking { api.getPrinter(id) }
                        if (printer == null) HttpResponse(404, jsonError("not_found", "Printer not found"))
                        else HttpResponse(200, JSONObject().put("printer", printer.toWebJson()))
                    }
                    request.method == "GET" && path == "/api/jobs" -> {
                        val jobs = runBlocking { api.listJobs() }
                        HttpResponse(200, JSONObject().put("jobs", JSONArray().apply { jobs.forEach { put(it.toWebJson()) } }))
                    }
                    request.method == "GET" && path == "/api/jobs/stream" -> {
                        val jobs = runBlocking { api.listJobs() }
                        HttpResponse(
                            200,
                            JSONObject().apply {
                                put("mode", "polling-ready")
                                put("jobs", JSONArray().apply { jobs.forEach { put(it.toWebJson()) } })
                                put("summary", JSONObject().apply {
                                    put("total", jobs.size)
                                    put("active", jobs.count { !it.lifecycleState.equals("COMPLETED", true) && !it.lifecycleState.equals("FAILED", true) && !it.lifecycleState.equals("CANCELED", true) })
                                    put("failed", jobs.count { it.lifecycleState.equals("FAILED", true) || it.status.equals("FAILED", true) })
                                    put("completed", jobs.count { it.lifecycleState.equals("COMPLETED", true) || it.status.equals("SUCCESS", true) })
                                })
                            },
                            headers = mapOf("Cache-Control" to "no-store")
                        )
                    }
                    request.method == "GET" && path == "/api/files" -> {
                        val files = UploadPathPolicy.listInside(api.uploadTargetDir())
                        HttpResponse(
                            200,
                            JSONObject().put("files", JSONArray().apply {
                                files.forEach { file ->
                                    put(
                                        JSONObject().apply {
                                            put("name", file.name)
                                            put("path", file.absolutePath)
                                            put("sizeBytes", file.length())
                                            put("lastModified", file.lastModified())
                                        }
                                    )
                                }
                            })
                        )
                    }
                    request.method == "POST" && path == "/api/upload" -> {
                        val bodyBytes = request.bodyBytes
                        if (bodyBytes.isEmpty()) {
                            HttpResponse(400, jsonError("empty_upload", "Body is empty"))
                        } else {
                            val name = request.headers["x-filename"]?.takeIf { it.isNotBlank() }
                                ?: "upload_${System.currentTimeMillis()}.bin"
                            val file = File(api.uploadTargetDir(), sanitizeFileName(name))
                            file.parentFile?.mkdirs()
                            file.writeBytes(bodyBytes)
                            HttpResponse(200, JSONObject().apply {
                                put("uploaded", true)
                                put("path", file.absolutePath)
                                put("sizeBytes", file.length())
                            })
                        }
                    }
                    request.method == "POST" && path == "/api/print" -> {
                        val body = request.jsonBody
                        val printerId = body?.optString("printerId").orEmpty()
                        val filePath = body?.optString("filePath").orEmpty()
                        val copies = body?.optInt("copies", 1) ?: 1
                        val pageRange = body?.optString("pageRange", "All") ?: "All"
                        val confined = UploadPathPolicy.resolveInside(api.uploadTargetDir(), filePath)
                        if (printerId.isBlank() || filePath.isBlank()) {
                            HttpResponse(400, jsonError("invalid_payload", "printerId and filePath are required"))
                        } else if (confined == null) {
                            HttpResponse(403, jsonError("path_not_allowed", "filePath must be a file in the upload directory"))
                        } else {
                            val submit = runBlocking {
                                api.submitPrint(
                                    printerId = printerId,
                                    filePath = confined.path,
                                    copies = copies.coerceIn(1, 999),
                                    pageRange = pageRange,
                                    traceId = traceId
                                )
                            }
                            if (submit.isFailure) {
                                HttpResponse(500, jsonError("print_failed", submit.exceptionOrNull()?.message ?: "Unknown print error"))
                            } else {
                                HttpResponse(
                                    200,
                                    JSONObject().apply {
                                        put("submitted", true)
                                        put("jobId", submit.getOrNull())
                                        put("traceId", traceId)
                                    }
                                )
                            }
                        }
                    }
                    request.method == "GET" && path.startsWith("/api/diagnostics/") -> {
                        val traceLookup = path.substringAfterLast('/')
                        HttpResponse(
                            200,
                            JSONObject().apply {
                                put("traceId", traceLookup)
                                put("records", JSONArray().apply {
                                    DiagnosticsEngine.trace(traceLookup).forEach { record ->
                                        put(
                                            JSONObject().apply {
                                                put("timestamp", record.timestamp)
                                                put("layer", record.layer)
                                                put("message", record.message)
                                                put("data", JSONObject(record.data))
                                            }
                                        )
                                    }
                                })
                            }
                        )
                    }
                    else -> HttpResponse(404, jsonError("not_found", "Endpoint not found"))
                }
            }
        }
    }

    private fun flutterWebBuildFile(relativePath: String): File? {
        val candidate = File(context.filesDir.parentFile, "tools/flutter_web_build/$relativePath")
        return candidate.takeIf { it.exists() && it.isFile }
    }

    private fun fileOrAssetResponse(file: File?, assetPath: String, contentType: String): HttpResponse {
        if (file != null) {
            return HttpResponse(
                status = 200,
                rawBody = file.readBytes(),
                contentType = contentType,
                headers = mapOf("Cache-Control" to "no-store")
            )
        }
        return assetResponse(assetPath, contentType)
    }

    private fun fileOrAssetChainResponse(file: File?, assetPaths: List<String>, contentType: String): HttpResponse {
        if (file != null) {
            return HttpResponse(
                status = 200,
                rawBody = file.readBytes(),
                contentType = contentType,
                headers = mapOf("Cache-Control" to "no-store")
            )
        }
        for (assetPath in assetPaths) {
            val response = assetResponse(assetPath, contentType)
            if (response.status == 200) return response
        }
        return HttpResponse(404, jsonError("not_found", "Asset not found"))
    }

    private fun validatePairingCode(code: String): Boolean {
        val now = System.currentTimeMillis()
        if (pairingCode.isBlank() || now > pairingExpiry) return false
        return WebPairingGuard.codesMatch(pairingCode, code)
    }

    private fun hasValidPendingCode(): Boolean = pairingCode.isNotBlank() && System.currentTimeMillis() <= pairingExpiry

    private fun issueSessionToken(): String {
        cleanupSessions()
        val token = UUID.randomUUID().toString().replace("-", "")
        sessionTokens[token] = System.currentTimeMillis() + config.sessionTtlMs
        return token
    }

    private fun isAuthorized(request: HttpRequest): Boolean {
        if (!config.requirePairing) return true
        cleanupSessions()
        val auth = request.headers["authorization"].orEmpty()
        val token = auth.substringAfter("Bearer ", "").trim()
        if (token.isBlank()) return false
        val expiresAt = sessionTokens[token] ?: return false
        return System.currentTimeMillis() <= expiresAt
    }

    private fun cleanupSessions() {
        val now = System.currentTimeMillis()
        val expired = sessionTokens.filterValues { it <= now }.keys.toList()
        expired.forEach { sessionTokens.remove(it) }
    }

    private fun rotatePairingCode() {
        val value = random.nextInt(900_000) + 100_000
        pairingCode = String.format(Locale.US, "%06d", value)
        pairingExpiry = System.currentTimeMillis() + config.pairingTtlMs
        guard.codeRotated()
    }

    /**
     * S-4: records a pairing-rotation attempt for [source] and returns whether it
     * is allowed — at most [MAX_PAIRING_ROTATIONS_PER_WINDOW] rotations per
     * rolling [PAIRING_RATE_WINDOW_MS] window per source address. Attempts beyond
     * the limit are rejected (HTTP 429) and NOT counted as rotations.
     */
    private fun registerPairingRotation(source: String): Boolean {
        val now = System.currentTimeMillis()
        val windowStart = now - PAIRING_RATE_WINDOW_MS
        val key = source.ifBlank { "unknown" }
        val timestamps = pairingRotationTimestampsBySource.getOrPut(key) { ArrayDeque() }
        synchronized(timestamps) {
            while (timestamps.isNotEmpty() && timestamps.first() < windowStart) {
                timestamps.removeFirst()
            }
            if (timestamps.size >= MAX_PAIRING_ROTATIONS_PER_WINDOW) return false
            timestamps.addLast(now)
            return true
        }
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace("..", "_").replace('\\', '_').replace('/', '_').trim().ifBlank {
            "upload_${System.currentTimeMillis()}.bin"
        }
    }

    private fun assetResponse(assetPath: String, contentType: String): HttpResponse {
        val cleanPath = assetPath.replace('\\', '/').removePrefix("/")
        val safePath = if (cleanPath.contains("..")) "" else cleanPath
        if (safePath.isBlank()) {
            return HttpResponse(404, jsonError("not_found", "Asset not found"))
        }
        return runCatching {
            val data = context.assets.open(safePath).use { it.readBytes() }
            HttpResponse(
                status = 200,
                rawBody = data,
                contentType = contentType,
                headers = mapOf("Cache-Control" to "no-store")
            )
        }.getOrElse {
            HttpResponse(404, jsonError("not_found", "Asset not found"))
        }
    }

    private fun readRequest(input: BufferedInputStream): HttpRequest? {
        val headersText = readHeaderText(input) ?: return null
        val lines = headersText.split("\r\n")
        if (lines.isEmpty()) return null
        val requestLine = lines.first().trim()
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.US)
        val path = parts[1]

        val headers = mutableMapOf<String, String>()
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val key = line.substring(0, idx).trim().lowercase(Locale.US)
            val value = line.substring(idx + 1).trim()
            headers[key] = value
        }

        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val body = if (contentLength > 0) {
            val bytes = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = input.read(bytes, read, contentLength - read)
                if (n <= 0) break
                read += n
            }
            if (read < contentLength) bytes.copyOf(read) else bytes
        } else {
            byteArrayOf()
        }

        val jsonBody = if (body.isNotEmpty()) {
            runCatching { JSONObject(String(body, StandardCharsets.UTF_8)) }.getOrNull()
        } else {
            null
        }

        return HttpRequest(
            method = method,
            path = path,
            headers = headers,
            bodyBytes = body,
            jsonBody = jsonBody
        )
    }

    private fun readHeaderText(input: BufferedInputStream): String? {
        val buffer = StringBuilder()
        var lastFour = ""
        while (true) {
            val b = input.read()
            if (b == -1) break
            val ch = b.toChar()
            buffer.append(ch)
            lastFour = (lastFour + ch).takeLast(4)
            if (lastFour == "\r\n\r\n") break
            if (buffer.length > 64 * 1024) return null
        }
        val text = buffer.toString()
        return if (text.isBlank()) null else text.removeSuffix("\r\n\r\n")
    }

    private fun writeJson(
        output: BufferedOutputStream,
        status: Int,
        payload: JSONObject,
        headers: Map<String, String> = emptyMap()
    ) {
        val body = payload.toString().toByteArray(StandardCharsets.UTF_8)
        writeBody(
            output = output,
            status = status,
            body = body,
            contentType = "application/json; charset=utf-8",
            headers = headers
        )
    }

    private fun writeBody(
        output: BufferedOutputStream,
        status: Int,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String> = emptyMap()
    ) {
        val header = buildString {
            append("HTTP/1.1 $status ${statusText(status)}\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n")
            headers.forEach { (k, v) -> append("$k: $v\r\n") }
            append("\r\n")
        }.toByteArray(StandardCharsets.UTF_8)
        output.write(header)
        output.write(body)
        output.flush()
    }

    private fun statusText(status: Int): String {
        return when (status) {
            200 -> "OK"
            201 -> "Created"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            409 -> "Conflict"
            429 -> "Too Many Requests"
            500 -> "Internal Server Error"
            else -> "OK"
        }
    }

    private fun jsonError(code: String, message: String): JSONObject {
        return JSONObject().apply {
            put("ok", false)
            put("errorCode", code)
            put("message", message)
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val bodyBytes: ByteArray,
        val jsonBody: JSONObject?
    )

    private data class HttpResponse(
        val status: Int,
        val payload: JSONObject? = null,
        val rawBody: ByteArray? = null,
        val contentType: String = "application/json; charset=utf-8",
        val headers: Map<String, String> = emptyMap()
    )

    private companion object {
        /** S-4: pair/start rotation ceiling per source within the rolling window. */
        const val MAX_PAIRING_ROTATIONS_PER_WINDOW = 5

        /** S-4: length of the rolling pair/start rate-limit window. */
        const val PAIRING_RATE_WINDOW_MS = 60_000L
    }
}

private fun PrinterDevice.toWebJson(): JSONObject {
    return JSONObject().apply {
        put("id", id)
        put("name", customName.ifBlank { name })
        put("ip", ip)
        put("vendor", brandHint)
        put("model", modelHint)
        put("catalogModelName", catalogModelName)
        put("catalogImageUrl", catalogImageUrl)
        put("catalogProductUrl", catalogProductUrl)
        put("catalogDriverUrl", catalogDriverUrl)
        put("catalogSource", catalogSource)
        put("status", status)
        put("deviceImageHint", deviceImageHint)
        put("vendorProfile", vendorProfile)
        put("smartRecommendation", smartRecommendation)
        put("statusSummary", lastStatusDetails)
        put("onlineTruth", onlineTruth)
        put("reachabilityTruth", reachabilityTruth)
        put("endpointHost", endpointHost)
        put("endpointPort", endpointPort)
        put("endpointPath", endpointPath)
        put("endpointClassification", endpointClassification)
        put("capabilityTruth", capabilityTruth)
        put("tonerStatus", tonerStatus)
        put("paperStatus", paperStatus)
        put("trayStatusJson", trayStatusJson)
        put("diagnosticsJson", diagnosticsJson)
    }
}

internal fun PrintJob.toWebJson(): JSONObject {
    return JSONObject().apply {
        put("id", id)
        put("printerId", printerId)
        put("printerName", printerName)
        put("documentName", documentName)
        // 34.1: a machine-readable field is a statement to software, so it may not claim a protocol that did not
        // carry the job. "protocol" is empty for a cable or Bluetooth job and "transport" says what did carry it.
        put("protocol", carriedProtocolOrEmpty())
        put("transport", transport.orEmpty())
        put("status", status)
        put("lifecycleState", lifecycleState)
        put("progressPercent", progressPercent)
        put("truthfulEstimate", truthfulEstimate)
        put("traceId", traceId)
        put("createdAt", createdAt)
        put("submittedAt", submittedAt)
        put("completedAt", completedAt)
        put("message", message)
        put("fileType", fileType)
    }
}
