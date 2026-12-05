package com.mtolba.printerhubpro.faults.web

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * The app's one implementation of [DocFetcher]: it fetches a vendor documentation page and returns its
 * text, or null.
 *
 * What it is allowed to do is deliberately narrow, because the pages are untrusted content:
 *  - `https` only, checked by [DocUrlPolicy] on the first URL and on every redirect hop. A redirect that
 *    leaves https is a refusal, not a follow, and there are at most [maxRedirects] of them.
 *  - the host is resolved before the connection is opened, and every resolved address is checked against
 *    the same private/loopback rules. A name that points inside the network is refused even though the
 *    name itself looks public.
 *  - a connect timeout and a read timeout, and a byte cap that is enforced while reading - a page that
 *    hangs or streams ten megabytes fails as null instead of freezing the flow or filling memory.
 *  - it returns text and nothing else. It does not follow links from the page, does not execute
 *    anything, and treats the page's own words as content that may become a proposed step, never as
 *    instructions to this app.
 *
 * It never throws for a network, TLS or HTTP failure: the caller shows "no fix found".
 */
class HttpDocFetcher(
    private val timeoutMs: Int = 8_000,
    private val maxBytes: Int = 2_000_000,
    private val maxRedirects: Int = 3,
    private val resolve: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() },
) : DocFetcher {

    override suspend fun fetch(url: String): String? = try {
        fetchFollowingRedirects(url.trim(), 0)
    } catch (t: Throwable) {
        null
    }

    private fun fetchFollowingRedirects(url: String, hop: Int): String? {
        if (hop > maxRedirects) return null
        val allowed = when (val verdict = DocUrlPolicy.check(url)) {
            is DocUrlPolicy.Verdict.Allowed -> verdict
            is DocUrlPolicy.Verdict.Refused -> return null
        }
        if (!resolvesToPublicAddress(allowed.host)) return null

        val connection = (URL(allowed.url).openConnection() as? HttpURLConnection) ?: return null
        return try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "TolbaPrint/fault-doc")
            connection.setRequestProperty("Accept", "text/html")
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location") ?: return null
                val next = URL(URL(allowed.url), location).toString()
                fetchFollowingRedirects(next, hop + 1)
            } else {
                if (code != 200) return null
                val declared = connection.contentLengthLong
                if (declared > maxBytes) return null
                readCapped(connection.inputStream)
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Every address the name resolves to must be public. One private answer is enough to refuse. */
    private fun resolvesToPublicAddress(host: String): Boolean = try {
        val addresses = resolve(host)
        addresses.isNotEmpty() && addresses.none { isForbiddenAddress(it) }
    } catch (t: Throwable) {
        false
    }

    private fun isForbiddenAddress(address: InetAddress): Boolean =
        address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress ||
            DocUrlPolicy.isForbiddenLiteral(address.hostAddress?.substringBefore('%').orEmpty())

    /** Reads at most [maxBytes]; anything longer is a refusal, not a truncated page. */
    private fun readCapped(stream: InputStream): String? {
        val buffer = ByteArrayOutputStreamCapped(maxBytes)
        if (!buffer.copyFrom(stream)) return null
        return buffer.text()
    }
}

/** A tiny capped sink, so the cap is enforced while reading rather than after the body is in memory. */
private class ByteArrayOutputStreamCapped(private val cap: Int) {
    private val chunks = ArrayList<ByteArray>()
    private var size = 0

    fun copyFrom(stream: InputStream): Boolean {
        val buf = ByteArray(16 * 1024)
        stream.use { input ->
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                if (read == 0) continue
                size += read
                if (size > cap) return false
                chunks.add(buf.copyOf(read))
            }
        }
        return true
    }

    fun text(): String {
        val all = ByteArray(size)
        var at = 0
        for (chunk in chunks) {
            System.arraycopy(chunk, 0, all, at, chunk.size)
            at += chunk.size
        }
        return String(all, Charsets.UTF_8)
    }
}
