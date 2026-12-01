package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.UUID

/**
 * Phase 52a (spec 52): print from a link. Downloads ONE http(s) document into
 * the app cache after strict checks; it never renders web pages. The caller
 * hands the file to the normal print-source flow. Needs a device to verify.
 */
object UrlPrintFetcher {
    const val MAX_BYTES = 25L * 1024 * 1024
    private const val MAX_REDIRECTS = 3

    data class Result(
        val ok: Boolean,
        val reason: String,
        val outputPath: String = "",
        val contentType: String = "",
        val bytes: Long = 0,
        val finalUrl: String = "",
        /** True when the document came over plain http (not encrypted in transit). */
        val insecure: Boolean = false
    )

    /** Pure URL check. Returns null when acceptable, else a reason code. */
    fun rejectReason(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty() || text.length > 2048) return "URL_INVALID"
        val uri = runCatching { URI(text) }.getOrNull() ?: return "URL_INVALID"
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return "URL_SCHEME_NOT_ALLOWED"
        if (scheme != "http" && scheme != "https") return "URL_SCHEME_NOT_ALLOWED"
        if (!uri.rawUserInfo.isNullOrEmpty()) return "URL_HAS_CREDENTIALS"
        // Trailing dot ("localhost.") and IPv6 brackets must not dodge the checks below.
        val host = uri.host?.lowercase(Locale.US).orEmpty().trimEnd('.').removePrefix("[").removeSuffix("]")
        if (host.isEmpty()) return "URL_INVALID"
        if (host == "localhost" || host.endsWith(".localhost") || host == "0.0.0.0" ||
            host.startsWith("127.") || host == "::1" || host == "::" || host.startsWith("::ffff:")
        ) return "URL_HOST_NOT_ALLOWED"
        // Cloud metadata / link-local endpoints are never a document.
        if (host.startsWith("169.254.")) return "URL_HOST_NOT_ALLOWED"
        return null
    }

    /**
     * Resolves the host and refuses loopback, wildcard, link-local (169.254/16, fe80::/10) and
     * multicast targets, so decimal/hex IPs and DNS names that point at them are caught too.
     * Private LAN ranges stay allowed on purpose (documents on a home server or NAS).
     * Must run off the main thread. An unresolvable host is refused.
     */
    fun resolvedHostRejectReason(host: String): String? {
        val addresses = runCatching { java.net.InetAddress.getAllByName(host) }.getOrNull()
            ?: return "URL_HOST_UNRESOLVED"
        return if (addresses.any { it.isLoopbackAddress || it.isAnyLocalAddress || it.isLinkLocalAddress || it.isMulticastAddress })
            "URL_HOST_NOT_ALLOWED" else null
    }

    /**
     * One place that turns a transport exception into the code the UI sees, so a timeout is never
     * reported as a generic network error. Tested directly: a live timeout needs a reachable host.
     */
    fun failureReason(t: Throwable): String = when (t) {
        is java.net.SocketTimeoutException -> FlutterUiBridgeContract.ErrorCodes.FETCH_TIMEOUT
        else -> FlutterUiBridgeContract.ErrorCodes.FETCH_NETWORK_ERROR
    }

    /** File kind from the first bytes; the server's Content-Type is only a hint. */
    fun sniffExtension(head: ByteArray): String? = when {
        head.size >= 5 && String(head, 0, 5, Charsets.ISO_8859_1) == "%PDF-" -> "pdf"
        head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() -> "jpg"
        head.size >= 8 && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() &&
            head[2] == 'N'.code.toByte() && head[3] == 'G'.code.toByte() -> "png"
        else -> null
    }

    /**
     * onProgress(bytesSoFar, declaredTotalOrNull) is throttled to ~4/s. isCancelled is polled
     * before each hop and between reads; a cancelled fetch deletes its partial file and returns
     * reason CANCELLED. Both default to off so existing callers are unchanged.
     */
    fun fetch(
        rawUrl: String,
        outputDir: File,
        timeoutMs: Int = 15_000,
        onProgress: ((Long, Long?) -> Unit)? = null,
        isCancelled: () -> Boolean = { false }
    ): Result {
        var current = rawUrl.trim()
        val timeout = timeoutMs.coerceIn(1_000, 60_000)
        outputDir.mkdirs()
        repeat(MAX_REDIRECTS + 1) { hop ->
            if (isCancelled()) return Result(false, FlutterUiBridgeContract.ErrorCodes.FETCH_CANCELLED)
            rejectReason(current)?.let { return Result(false, it) }
            runCatching { URI(current).host }.getOrNull()?.let { h ->
                resolvedHostRejectReason(h)?.let { return Result(false, it) }
            }
            val startedHttps = current.startsWith("https://", ignoreCase = true)
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeout
                readTimeout = timeout
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "TolbaPrint/52a")
                setRequestProperty("Accept", "application/pdf,image/jpeg,image/png")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location").orEmpty()
                    if (hop >= MAX_REDIRECTS || location.isBlank()) return Result(false, "TOO_MANY_REDIRECTS")
                    val next = runCatching { URI(current).resolve(location).toString() }.getOrNull()
                        ?: return Result(false, "URL_INVALID")
                    if (startedHttps && next.startsWith("http://", ignoreCase = true)) {
                        return Result(false, "REDIRECT_DOWNGRADES_TO_HTTP")
                    }
                    current = next
                    return@repeat
                }
                if (code !in 200..299) return Result(false, "HTTP_$code")
                val declared = conn.contentLengthLong
                if (declared > MAX_BYTES) return Result(false, FlutterUiBridgeContract.ErrorCodes.FETCH_FILE_TOO_LARGE)
                val tmp = File(outputDir, "url_${UUID.randomUUID()}.part")
                var total = 0L
                val deadline = System.currentTimeMillis() + 120_000L
                var head = ByteArray(0)
                var lastEmit = 0L
                val totalOrNull = declared.takeIf { it > 0 }
                onProgress?.invoke(0L, totalOrNull)
                conn.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (isCancelled()) {
                                tmp.delete()
                                return Result(false, FlutterUiBridgeContract.ErrorCodes.FETCH_CANCELLED)
                            }
                            if (head.size < 16) head = (head + buf.copyOf(minOf(n, 16 - head.size)))
                            total += n
                            if (System.currentTimeMillis() > deadline) {
                                tmp.delete()
                                return Result(false, "DOWNLOAD_TOO_SLOW")
                            }
                            if (total > MAX_BYTES) {
                                tmp.delete()
                                return Result(false, FlutterUiBridgeContract.ErrorCodes.FETCH_FILE_TOO_LARGE)
                            }
                            out.write(buf, 0, n)
                            val now = System.currentTimeMillis()
                            if (onProgress != null && now - lastEmit >= 250) {
                                lastEmit = now
                                onProgress(total, totalOrNull)
                            }
                        }
                    }
                }
                if (total <= 0L) {
                    tmp.delete()
                    return Result(false, "EMPTY_DOCUMENT")
                }
                val ext = sniffExtension(head)
                if (ext == null) {
                    tmp.delete()
                    return Result(false, "UNSUPPORTED_FILE_TYPE")
                }
                val finalFile = File(outputDir, "link_${UUID.randomUUID()}.$ext")
                if (!tmp.renameTo(finalFile)) {
                    tmp.delete()
                    return Result(false, "STORE_FAILED")
                }
                return Result(
                    ok = true,
                    reason = "DOWNLOADED",
                    outputPath = finalFile.absolutePath,
                    contentType = conn.contentType.orEmpty(),
                    bytes = total,
                    finalUrl = current,
                    insecure = current.startsWith("http://", ignoreCase = true)
                )
            } catch (t: Throwable) {
                // Stable code only; the exception class never reaches the UI.
                return Result(false, failureReason(t))
            } finally {
                conn.disconnect()
            }
        }
        return Result(false, "TOO_MANY_REDIRECTS")
    }
}
