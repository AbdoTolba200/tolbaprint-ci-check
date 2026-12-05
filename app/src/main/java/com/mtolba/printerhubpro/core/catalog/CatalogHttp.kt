package com.mtolba.printerhubpro.core.catalog

import java.net.HttpURLConnection
import java.net.URL

/** [body] is null on 304. [etag] is the server's validator for the body, when it sent one. */
class CatalogHttpResult(val status: Int, val body: ByteArray?, val etag: String?)

/**
 * The only network call in the catalog. It is a plain HTTPS GET of a public static file, not printer discovery
 * and not a printer protocol, so it does not belong to the discovery and network code moving to Rust. If a Rust
 * HTTP client is wanted later, only the implementation of this interface changes. Throws on any failure.
 */
fun interface CatalogHttp {
    fun get(url: String, ifNoneMatch: String?, maxBytes: Int): CatalogHttpResult
}

class UrlConnectionCatalogHttp(
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 15_000
) : CatalogHttp {
    override fun get(url: String, ifNoneMatch: String?, maxBytes: Int): CatalogHttpResult {
        require(url.startsWith("https://")) { "https only" }
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = connectTimeoutMs
            c.readTimeout = readTimeoutMs
            c.instanceFollowRedirects = true
            c.requestMethod = "GET"
            ifNoneMatch?.let { c.setRequestProperty("If-None-Match", it) }
            val status = c.responseCode
            if (status == 304) return CatalogHttpResult(304, null, c.getHeaderField("ETag"))
            if (status != 200) return CatalogHttpResult(status, null, null)
            val declared = c.contentLengthLong
            if (declared > maxBytes) error("body larger than $maxBytes")
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > maxBytes) error("body larger than $maxBytes")
                    out.write(buf, 0, n)
                }
            }
            return CatalogHttpResult(200, out.toByteArray(), c.getHeaderField("ETag"))
        } finally {
            c.disconnect()
        }
    }
}
