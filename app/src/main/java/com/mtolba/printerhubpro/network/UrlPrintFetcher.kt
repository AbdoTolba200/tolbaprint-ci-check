package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.document.ImageFormatSniffer
import com.mtolba.printerhubpro.document.SniffedImage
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
    fun sniffExtension(head: ByteArray): String? {
        if (head.size >= 5 && String(head, 0, 5, Charsets.ISO_8859_1) == "%PDF-") return "pdf"
        // 8.14: the image signatures come from the sniffer rather than from a third copy of the
        // magic numbers. This fetch still accepts only the two image types it can name for a link,
        // so WEBP and HEIC stay unsupported here even though the sniffer can recognise them.
        return when (ImageFormatSniffer.sniff(head)) {
            SniffedImage.JPEG -> "jpg"
            SniffedImage.PNG -> "png"
            SniffedImage.WEBP, SniffedImage.HEIC, null -> null
        }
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
    // ---- Row 52.23: article fetch. Network belongs below the Dart layer (row2.7), so the rules
    // that decide whether a link may be fetched and what comes back live here, not in article_fetcher.dart.

    const val ARTICLE_MAX_BYTES = 2 * 1024 * 1024
    private const val ARTICLE_MAX_REDIRECTS = 5

    const val ARTICLE_OK = "ARTICLE_OK"
    const val ARTICLE_INVALID_LINK = "ARTICLE_INVALID_LINK"
    const val ARTICLE_NOT_HTTPS = "ARTICLE_NOT_HTTPS"
    const val ARTICLE_HOST_NOT_ALLOWED = "ARTICLE_HOST_NOT_ALLOWED"
    const val ARTICLE_ACCESS_REFUSED = "ARTICLE_ACCESS_REFUSED"
    const val ARTICLE_NOT_HTML = "ARTICLE_NOT_HTML"
    const val ARTICLE_TOO_LARGE = "ARTICLE_TOO_LARGE"
    const val ARTICLE_NETWORK = "ARTICLE_NETWORK"
    const val ARTICLE_TOO_MANY_REDIRECTS = "ARTICLE_TOO_MANY_REDIRECTS"
    const val ARTICLE_HTTP_PREFIX = "ARTICLE_HTTP_"

    data class HtmlResult(
        val ok: Boolean,
        val reason: String,
        val html: String = "",
        val finalUrl: String = "",
        val status: Int = 0
    )

    /**
     * True when [host] must never be fetched: this device, a private or link-local range, or a
     * name that cannot be a public site. Same list the Dart fetcher enforced before the move.
     */
    fun articleHostBlocked(host: String): Boolean {
        // java.net.URI keeps the brackets on an IPv6 literal ("[::1]"), so strip them here.
        val h = host.lowercase(Locale.US).removeSurrounding("[", "]")
        if (h.isEmpty()) return true
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") ||
            h.endsWith(".internal") || h.endsWith(".lan")
        ) {
            return true
        }
        if (h.contains(":")) {
            // IPv6 literal (URI.host drops the brackets).
            if (h == "::" || h == "::1") return true
            if (h.startsWith("::ffff:")) return true // v4-mapped: not checked, refuse
            if (h.startsWith("fc") || h.startsWith("fd")) return true // fc00::/7
            if (Regex("^fe[89ab]").containsMatchIn(h)) return true // fe80::/10
            return false
        }
        val v4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$").find(h)
        if (v4 != null) {
            val o = (1..4).map { v4.groupValues[it].toInt() }
            if (o.any { it > 255 }) return true
            if (o[0] == 0 || o[0] == 10 || o[0] == 127 || o[0] >= 224) return true
            if (o[0] == 169 && o[1] == 254) return true
            if (o[0] == 172 && o[1] in 16..31) return true
            if (o[0] == 192 && o[1] == 168) return true
            if (o[0] == 100 && o[1] in 64..127) return true // CGNAT
            return false
        }
        // A single-label name (no dot) is an intranet host, not a public site.
        return !h.contains('.')
    }

    /** Null when [raw] may be fetched; otherwise the stable reason code for refusing it. */
    fun articleRejectReason(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty() || text.length > 2048) return ARTICLE_INVALID_LINK
        val uri = runCatching { URI(text) }.getOrNull() ?: return ARTICLE_INVALID_LINK
        if (uri.host.isNullOrEmpty()) return ARTICLE_INVALID_LINK
        if (!uri.rawUserInfo.isNullOrEmpty()) return ARTICLE_INVALID_LINK
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return ARTICLE_INVALID_LINK
        if (scheme == "http") return ARTICLE_NOT_HTTPS
        if (scheme != "https") return ARTICLE_INVALID_LINK
        if (articleHostBlocked(uri.host)) return ARTICLE_HOST_NOT_ALLOWED
        return null
    }

    fun isHtmlContentType(contentType: String?): Boolean {
        val v = contentType?.lowercase(Locale.US).orEmpty()
        return v.startsWith("text/html") || v.startsWith("application/xhtml+xml")
    }

    private fun charsetOf(contentType: String?): String {
        val m = Regex("charset\\s*=\\s*\"?([A-Za-z0-9_\\-]+)", RegexOption.IGNORE_CASE)
            .find(contentType.orEmpty()) ?: return "UTF-8"
        return m.groupValues[1]
    }

    /**
     * Fetches one html document for the article reader. Every hop is re-checked, redirects are
     * followed by hand so a hop cannot leave https or reach a private host, and the body is capped.
     * Reasons are stable codes; the exception class never reaches the UI.
     */
    fun fetchHtml(
        rawUrl: String,
        timeoutMs: Int = 20_000,
        // Test seams (row 52.23). Defaults are the real behaviour. They exist so a unit test can
        // drive the hop loop without a socket; production callers pass neither.
        openConnection: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
        resolveReject: (String) -> String? = { resolvedHostRejectReason(it) }
    ): HtmlResult {
        var current = rawUrl.trim()
        val timeout = timeoutMs.coerceIn(1_000, 60_000)
        repeat(ARTICLE_MAX_REDIRECTS + 1) { hop ->
            articleRejectReason(current)?.let { return HtmlResult(false, it) }
            // The resolved-address check the print path makes, on this hop too: a public name that
            // resolves to loopback, link-local, any-local or multicast is refused before connecting.
            runCatching { URI(current).host }.getOrNull()?.let { h ->
                when (resolveReject(h)) {
                    null -> Unit
                    "URL_HOST_NOT_ALLOWED" -> return HtmlResult(false, ARTICLE_HOST_NOT_ALLOWED)
                    else -> return HtmlResult(false, ARTICLE_NETWORK)
                }
            }
            val conn = openConnection(current).apply {
                connectTimeout = timeout
                readTimeout = timeout
                // Redirects are followed by hand above so every hop is re-checked. Never true.
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "TolbaPrint/1.0 (article print)")
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
            }
            try {
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val location = conn.getHeaderField("Location").orEmpty()
                    if (location.isBlank()) return HtmlResult(false, ARTICLE_HTTP_PREFIX + code, status = code)
                    if (hop >= ARTICLE_MAX_REDIRECTS) return HtmlResult(false, ARTICLE_TOO_MANY_REDIRECTS, status = code)
                    val next = runCatching { URI(current).resolve(location).toString() }.getOrNull()
                        ?: return HtmlResult(false, ARTICLE_INVALID_LINK, status = code)
                    current = next
                    return@repeat
                }
                if (code == 401 || code == 402 || code == 403 || code == 407) {
                    return HtmlResult(false, ARTICLE_ACCESS_REFUSED, status = code)
                }
                if (code !in 200..299) return HtmlResult(false, ARTICLE_HTTP_PREFIX + code, status = code)
                if (!isHtmlContentType(conn.contentType)) {
                    return HtmlResult(false, ARTICLE_NOT_HTML, status = code)
                }
                if (conn.contentLengthLong > ARTICLE_MAX_BYTES) {
                    return HtmlResult(false, ARTICLE_TOO_LARGE, status = code)
                }
                val bytes = java.io.ByteArrayOutputStream()
                conn.inputStream.use { input ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        bytes.write(buf, 0, n)
                        if (bytes.size() > ARTICLE_MAX_BYTES) {
                            return HtmlResult(false, ARTICLE_TOO_LARGE, status = code)
                        }
                    }
                }
                if (bytes.size() == 0) return HtmlResult(false, ARTICLE_NOT_HTML, status = code)
                val html = runCatching {
                    String(bytes.toByteArray(), java.nio.charset.Charset.forName(charsetOf(conn.contentType)))
                }.getOrElse { String(bytes.toByteArray(), Charsets.UTF_8) }
                return HtmlResult(true, ARTICLE_OK, html = html, finalUrl = current, status = code)
            } catch (_: Throwable) {
                return HtmlResult(false, ARTICLE_NETWORK, status = 0)
            } finally {
                conn.disconnect()
            }
        }
        return HtmlResult(false, ARTICLE_TOO_MANY_REDIRECTS)
    }
}
