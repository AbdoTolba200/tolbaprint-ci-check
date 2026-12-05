package com.mtolba.printerhubpro.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 46.3 (update path only). The bundled catalog is the source of truth; a remote catalog is an optional overlay.
 * Nothing here throws or waits past [timeoutMs]: if the fetch fails, times out, is unreadable, has another schemaVersion
 * or is not newer than the bundled catalogVersion, the bundled JSON is returned unchanged and nothing is reported.
 * Newer remote models replace bundled ones with the same company+model name and add new ones; everything else
 * (vendors, troubleshooting, bundled-only models) stays. No contribution pipeline (decided: later).
 */
object CatalogOverlay {
    /** Whatever fetches the remote document (HTTPS in the app, a fake in tests). May throw or return null. */
    fun interface Source { fun fetch(): String? }

    const val DEFAULT_TIMEOUT_MS = 4000L

    fun catalogVersion(json: String): Int =
        runCatching { JSONObject(json).optInt("catalogVersion", 0) }.getOrDefault(0)

    /** Returns the catalog JSON to use. Never throws. [cachedRemote] is a previously accepted remote document. */
    fun resolve(bundled: String, source: Source?, timeoutMs: Long = DEFAULT_TIMEOUT_MS, cachedRemote: String? = null): String {
        var best = bundled
        for (candidate in listOf(cachedRemote, fetchWithin(source, timeoutMs))) {
            if (candidate != null) best = runCatching { mergeIfNewer(best, candidate) }.getOrDefault(best)
        }
        return best
    }

    /** The remote document alone when it would be accepted over [bundled] (for caching), else null. */
    fun acceptable(bundled: String, remote: String?): String? =
        if (remote != null && runCatching { mergeIfNewer(bundled, remote) != bundled }.getOrDefault(false)) remote else null

    internal fun mergeIfNewer(base: String, remote: String): String {
        val b = JSONObject(base)
        val r = JSONObject(remote)
        if (r.optInt("schemaVersion", -1) != b.optInt("schemaVersion", -2)) return base
        if (r.optInt("catalogVersion", 0) <= b.optInt("catalogVersion", 0)) return base
        val remoteModels = r.optJSONArray("models") ?: return base
        val merged = LinkedHashMap<String, JSONObject>()
        val baseModels = b.optJSONArray("models") ?: JSONArray()
        for (i in 0 until baseModels.length()) baseModels.optJSONObject(i)?.let { key(it)?.let { k -> merged[k] = it } }
        for (i in 0 until remoteModels.length()) remoteModels.optJSONObject(i)?.let { key(it)?.let { k -> merged[k] = it } }
        val out = JSONObject(base)
        out.put("models", JSONArray().also { a -> merged.values.forEach { a.put(it) } })
        out.put("catalogVersion", r.optInt("catalogVersion"))
        return out.toString()
    }

    private fun key(m: JSONObject): String? {
        val v = m.optString("vendor", "").trim(); val n = m.optString("canonicalName", "").trim()
        return if (v.isEmpty() || n.isEmpty()) null else (v + "|" + n).lowercase(Locale.US)
    }

    private fun fetchWithin(source: Source?, timeoutMs: Long): String? {
        if (source == null) return null
        val ex = Executors.newSingleThreadExecutor { r -> Thread(r, "catalog-overlay").apply { isDaemon = true } }
        return try {
            ex.submit(Callable { source.fetch() }).get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            null
        } finally {
            ex.shutdownNow()
        }
    }
}
