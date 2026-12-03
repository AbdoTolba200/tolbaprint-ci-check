package com.mtolba.printerhubpro.core

import android.content.Context
import android.util.Log
import com.mtolba.printerhubpro.model.PrinterDevice
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

class OnlinePrinterIdentityResolver(
    context: Context,
    private val catalog: PrinterKnowledgeCatalog
) {
    private val appContext = context.applicationContext
    private val cache = OnlinePrinterIdentityCache(appContext)
    private val tag = "OnlineIdentityResolver"

    suspend fun enrich(printer: PrinterDevice, timeoutMs: Int = 3200): PrinterDevice = withContext(Dispatchers.IO) {
        val base = printer.copy(catalogResolvedAt = System.currentTimeMillis())
        catalog.bestModelMatch(base)?.let { localModel ->
            return@withContext applyCatalogEntry(base, localModel)
        }

        val cacheKey = identityKey(base)
        cache.get(cacheKey)?.let { cached ->
            return@withContext applyResolved(base, cached)
        }

        val resolved = withTimeoutOrNull(timeoutMs.toLong()) { resolveOnline(base) }
        if (resolved != null) {
            cache.put(cacheKey, resolved)
            return@withContext applyResolved(base, resolved)
        }

        applyCatalogFallback(base)
    }

    private suspend fun resolveOnline(printer: PrinterDevice): ResolvedCatalogEntry? {
        val vendor = normalizedVendor(printer)
        val model = normalizedModel(printer)
        if (vendor.isBlank() && model.isBlank()) return null

        val domains = officialDomainsFor(vendor)
        val identityQuery = listOf(vendor, model).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (identityQuery.isBlank()) return null

        val productUrl = searchOfficial(identityQuery, domains)
            ?: searchOfficial("$identityQuery printer", domains)
        val productHtml = productUrl?.let { fetchText(it) }.orEmpty()
        val canonicalName = extractCanonicalModelName(productHtml, printer, productUrl)
        val imageUrl = extractPreferredImage(productHtml, productUrl).orEmpty()
        val driverUrl = searchOfficial("$identityQuery driver support", domains)
            ?: if (!productUrl.isNullOrBlank() && productUrl.contains("support", true)) productUrl else null

        val confidence = scoreResolution(
            printer = printer,
            canonicalName = canonicalName,
            productUrl = productUrl.orEmpty(),
            imageUrl = imageUrl,
            driverUrl = driverUrl.orEmpty()
        )
        if (confidence < 35) return null

        return ResolvedCatalogEntry(
            canonicalModel = canonicalName.ifBlank {
                listOf(printer.catalogModelName, printer.modelHint, printer.name).firstOrNull { it.isNotBlank() }.orEmpty()
            },
            imageHint = deriveImageHint(canonicalName, printer),
            imageUrl = imageUrl,
            productUrl = productUrl.orEmpty(),
            driverUrl = driverUrl.orEmpty(),
            source = "ONLINE",
            confidence = confidence,
            vendorProfile = vendor.ifBlank { printer.vendorProfile },
            notes = listOf(
                if (productUrl.isNullOrBlank()) "" else "Official page matched",
                if (driverUrl.isNullOrBlank()) "" else "Support/driver page matched",
                if (imageUrl.isBlank()) "No remote image; using profile fallback if needed" else "Remote product image resolved"
            ).filter { it.isNotBlank() }.joinToString(" | ")
        )
    }

    private fun applyCatalogEntry(printer: PrinterDevice, entry: PrinterKnowledgeCatalog.ModelEntry): PrinterDevice {
        val confidence = maxOf(printer.compatibilityScore, 92)
        return printer.copy(
            catalogModelName = entry.canonicalName,
            modelHintInferred = if (printer.modelHintInferred.isBlank()) entry.canonicalName else printer.modelHintInferred,
            vendorProfile = entry.vendor.ifBlank { printer.vendorProfile },
            deviceKind = if (printer.deviceKind.contains("ØºÙŠØ± Ù…Ø¹Ø±ÙˆÙ") || printer.deviceKind.equals("Unknown", true)) entry.deviceKind else printer.deviceKind,
            deviceImageHint = entry.imageHint.ifBlank { printer.deviceImageHint },
            catalogProductUrl = entry.productUrl,
            catalogDriverUrl = entry.driverUrl,
            catalogSource = "EXACT_MODEL",
            catalogResolvedAt = System.currentTimeMillis(),
            compatibilityScore = confidence,
            smartRecommendation = listOf(
                printer.smartRecommendation,
                "ØªÙ…Øª Ù…Ø·Ø§Ø¨Ù‚Ø© Ø§Ù„Ø·Ø§Ø¨Ø¹Ø© Ù…Ø¹ Ø§Ù„ÙƒØ§ØªØ§Ù„ÙˆØ¬ Ø§Ù„Ù…Ø­Ù„ÙŠ Ø¨Ø¯Ù‚Ø© Ø¹Ø§Ù„ÙŠØ©."
            ).filter { it.isNotBlank() }.distinct().joinToString(" | "),
            compatibilityNotes = listOf(
                printer.compatibilityNotes,
                entry.notes,
                "Catalog source: LOCAL_CATALOG",
                "Catalog match type: EXACT_MODEL"
            ).filter { it.isNotBlank() }.distinct().joinToString(" | ")
        )
    }

    private fun applyResolved(printer: PrinterDevice, entry: ResolvedCatalogEntry): PrinterDevice {
        val canonicalName = entry.canonicalModel.ifBlank { printer.catalogModelName.ifBlank { printer.modelHint } }
        val imageHint = entry.imageHint.ifBlank { deriveImageHint(canonicalName, printer) }
        val matchType = when {
            entry.confidence >= 90 -> "EXACT_MODEL"
            entry.confidence >= 78 -> "FAMILY_MATCH"
            entry.confidence >= 62 -> "VENDOR_CLASS_MATCH"
            else -> "GENERIC_FALLBACK"
        }
        return printer.copy(
            catalogModelName = canonicalName,
            modelHintInferred = canonicalName.ifBlank { printer.modelHintInferred },
            catalogImageUrl = entry.imageUrl,
            catalogProductUrl = entry.productUrl,
            catalogDriverUrl = entry.driverUrl,
            catalogSource = matchType,
            catalogResolvedAt = System.currentTimeMillis(),
            deviceImageHint = imageHint,
            vendorProfile = entry.vendorProfile.ifBlank { printer.vendorProfile },
            compatibilityScore = maxOf(printer.compatibilityScore, entry.confidence.coerceIn(0, 100)),
            smartRecommendation = listOf(
                printer.smartRecommendation,
                if (entry.source == "ONLINE") "Identity was enriched from an official online source." else "Identity was enriched from a local/cached source.",
                "Catalog match type: $matchType"
            ).filter { it.isNotBlank() }.distinct().joinToString(" | "),
            compatibilityNotes = listOf(
                printer.compatibilityNotes,
                entry.notes,
                "Catalog source: ${entry.source}",
                "Catalog match type: $matchType"
            ).filter { it.isNotBlank() }.distinct().joinToString(" | ")
        )
    }
    private fun applyCatalogFallback(printer: PrinterDevice): PrinterDevice {
        val text = listOf(
            printer.catalogModelName,
            printer.modelHint,
            printer.deviceKind,
            printer.vendorProfile,
            printer.brandHint,
            printer.name
        ).joinToString(" ").lowercase(Locale.US)
        val hasModelLikeClue = listOf(
            "laserjet", "officejet", "ecotank", "pixma", "imagerunner", "mfc", "hl-", "zd", "zt"
        ).any { text.contains(it) }
        val hasVendorClue = printer.vendorProfile.isNotBlank() || printer.brandHint.isNotBlank()
        val matchType = when {
            hasModelLikeClue -> "FAMILY_MATCH"
            hasVendorClue -> "VENDOR_CLASS_MATCH"
            else -> "GENERIC_FALLBACK"
        }
        val fallbackModel = printer.catalogModelName.ifBlank { printer.modelHint.ifBlank { printer.name } }
        val imageHint = deriveImageHint(fallbackModel, printer).ifBlank { "generic" }
        return printer.copy(
            catalogSource = matchType,
            catalogModelName = fallbackModel,
            deviceImageHint = imageHint,
            smartRecommendation = listOf(
                printer.smartRecommendation,
                "Online catalog lookup is unavailable right now; using deterministic local visual fallback.",
                "Catalog match type: $matchType"
            ).filter { it.isNotBlank() }.distinct().joinToString(" | "),
            compatibilityNotes = listOf(
                printer.compatibilityNotes,
                "Catalog source: LOCAL_FALLBACK",
                "Catalog match type: $matchType"
            ).filter { it.isNotBlank() }.distinct().joinToString(" | ")
        )
    }
    private fun searchOfficial(query: String, domains: Set<String>): String? {
        if (query.isBlank()) return null
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val ddgUrl = "https://html.duckduckgo.com/html/?q=$encoded"
        val html = fetchText(ddgUrl) ?: return null
        val candidates = mutableListOf<String>()

        val redirectRegex = Regex("""uddg=([^&"']+)""", RegexOption.IGNORE_CASE)
        redirectRegex.findAll(html).forEach { match ->
            val decoded = runCatching {
                URLDecoder.decode(match.groupValues[1], StandardCharsets.UTF_8.name())
            }.getOrNull().orEmpty()
            if (decoded.startsWith("http", true)) candidates += decoded
        }

        val directRegex = Regex("""href="(https?://[^"]+)""", RegexOption.IGNORE_CASE)
        directRegex.findAll(html).forEach { match ->
            val decoded = match.groupValues[1]
            if (decoded.startsWith("http", true)) candidates += decoded
        }

        return candidates
            .map { it.trim() }
            .filter { candidate -> domains.any { domain -> candidate.contains(domain, true) } }
            .sortedByDescending { candidate -> domainScore(candidate, domains) }
            .firstOrNull()
    }

    private fun fetchText(url: String, timeoutMs: Int = 2200): String? {
        return runCatching {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "TolbaPrint/4.0 IdentityResolver")
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        }.onFailure {
            Log.d(tag, "fetchText failed for $url: ${it.message}")
        }.getOrNull()
    }

    private fun extractCanonicalModelName(html: String, printer: PrinterDevice, productUrl: String?): String {
        val fromMeta = metaContent(html, "og:title")
            ?: metaContent(html, "twitter:title")
        val fromTitle = Regex("""<title>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)
        val chosen = listOf(fromMeta, fromTitle, printer.catalogModelName, printer.modelHint, printer.name)
            .firstOrNull { !it.isNullOrBlank() }
            .orEmpty()
            .replace(Regex("""\s*[-|].*$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (chosen.isNotBlank()) return chosen
        return productUrl?.substringAfterLast('/')?.replace('-', ' ')?.trim().orEmpty()
    }

    private fun extractPreferredImage(html: String, productUrl: String?): String? {
        val meta = metaContent(html, "og:image")
            ?: metaContent(html, "twitter:image")
        if (!meta.isNullOrBlank()) return meta.absoluteAgainst(productUrl)
        val imgMatch = Regex(
            """<img[^>]+src="([^"]+)"[^>]*(product|printer|hero|device)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(html)?.groupValues?.getOrNull(1)
        return imgMatch?.absoluteAgainst(productUrl)
    }

    private fun metaContent(html: String, property: String): String? {
        val regex = Regex(
            """<meta[^>]+(?:property|name)="${Regex.escape(property)}"[^>]+content="([^"]+)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        return regex.find(html)?.groupValues?.getOrNull(1)
    }

    private fun String.absoluteAgainst(baseUrl: String?): String {
        if (startsWith("http://", true) || startsWith("https://", true)) return this
        if (startsWith("//")) return "https:$this"
        val base = baseUrl ?: return this
        return runCatching { URL(URL(base), this).toString() }.getOrDefault(this)
    }

    private fun scoreResolution(
        printer: PrinterDevice,
        canonicalName: String,
        productUrl: String,
        imageUrl: String,
        driverUrl: String
    ): Int {
        var score = 20
        val identity = listOf(printer.brandHint, printer.modelHint, printer.name, printer.catalogModelName)
            .joinToString(" ")
            .lowercase(Locale.US)
        val normalizedCanonical = canonicalName.lowercase(Locale.US)
        if (normalizedCanonical.isNotBlank() && identity.contains(normalizedCanonical.take(12))) score += 25
        if (productUrl.isNotBlank()) score += 20
        if (imageUrl.isNotBlank()) score += 20
        if (driverUrl.isNotBlank()) score += 10
        if (printer.brandHint.isNotBlank() && productUrl.contains(printer.brandHint, true)) score += 10
        return score.coerceAtMost(100)
    }

    private fun identityKey(printer: PrinterDevice): String {
        return listOf(printer.brandHint, printer.modelHint, printer.name, printer.vendorProfile)
            .joinToString(" ")
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9]+"""), "_")
            .trim('_')
            .ifBlank { printer.ip.replace('.', '_') }
    }

    private fun normalizedVendor(printer: PrinterDevice): String {
        return listOf(printer.brandHint, printer.vendorProfile, printer.name)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
            .substringBefore('|')
            .trim()
    }

    private fun normalizedModel(printer: PrinterDevice): String {
        val fromCatalog = printer.catalogModelName.takeIf { it.isNotBlank() }
        val fromHint = printer.modelHint.takeIf { it.isNotBlank() }
        val fromName = listOf(printer.customName, printer.name).firstOrNull { it.isNotBlank() }
        return listOf(fromCatalog, fromHint, fromName)
            .firstOrNull { !it.isNullOrBlank() }
            .orEmpty()
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun deriveImageHint(canonicalName: String, printer: PrinterDevice): String {
        val text = listOf(canonicalName, printer.deviceImageHint, printer.deviceKind, printer.vendorProfile, printer.brandHint)
            .joinToString(" ")
            .lowercase(Locale.US)
        return when {
            "ecotank" in text || "tank" in text || "ink" in text -> "inktank"
            "laser" in text || "laserjet" in text -> "laser-office"
            "pixma" in text || "photo" in text -> "photo-pixma"
            "label" in text || "zebra" in text -> "label-thermal"
            "thermal" in text || "receipt" in text -> "thermal"
            "mfp" in text || "multifunction" in text || "imagerunner" in text -> "mfp-enterprise"
            else -> printer.deviceImageHint.ifBlank { "generic" }
        }
    }

    private fun officialDomainsFor(vendor: String): Set<String> {
        val v = vendor.lowercase(Locale.US)
        return when {
            "hp" in v || "hewlett" in v || "laserjet" in v || "officejet" in v -> setOf("hp.com", "support.hp.com")
            "epson" in v || "ecotank" in v || "workforce" in v -> setOf("epson.com")
            "brother" in v || "mfc" in v || "dcp" in v -> setOf("brother.com", "support.brother.com")
            "canon" in v || "pixma" in v || "imagerunner" in v -> setOf("canon.com", "usa.canon.com")
            "xerox" in v || "phaser" in v || "workcentre" in v -> setOf("xerox.com", "support.xerox.com")
            "lexmark" in v -> setOf("lexmark.com", "support.lexmark.com")
            "zebra" in v || "zpl" in v || "zd" in v || "zt" in v -> setOf("zebra.com")
            "ricoh" in v -> setOf("ricoh.com")
            "kyocera" in v || "ecosys" in v -> setOf("kyoceradocumentsolutions.com")
            else -> setOf("hp.com", "epson.com", "brother.com", "canon.com", "xerox.com", "lexmark.com", "zebra.com")
        }
    }

    private fun domainScore(candidate: String, domains: Set<String>): Int {
        var score = 0
        domains.forEach { domain -> if (candidate.contains(domain, true)) score += 10 }
        if (candidate.contains("support", true)) score += 8
        if (candidate.contains("product", true)) score += 5
        if (candidate.contains("printer", true)) score += 3
        return score
    }
}

data class ResolvedCatalogEntry(
    val canonicalModel: String,
    val imageHint: String,
    val imageUrl: String,
    val productUrl: String,
    val driverUrl: String,
    val source: String,
    val confidence: Int,
    val vendorProfile: String,
    val notes: String
)

private class OnlinePrinterIdentityCache(context: Context) {
    private val prefs = context.getSharedPreferences("tolbaprint_identity_cache", Context.MODE_PRIVATE)

    fun get(key: String): ResolvedCatalogEntry? {
        val raw = prefs.getString(key, null) ?: return null
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return ResolvedCatalogEntry(
            canonicalModel = obj.optString("canonicalModel", ""),
            imageHint = obj.optString("imageHint", ""),
            imageUrl = obj.optString("imageUrl", ""),
            productUrl = obj.optString("productUrl", ""),
            driverUrl = obj.optString("driverUrl", ""),
            source = obj.optString("source", "CACHE"),
            confidence = obj.optInt("confidence", 0),
            vendorProfile = obj.optString("vendorProfile", ""),
            notes = obj.optString("notes", "")
        )
    }

    fun put(key: String, value: ResolvedCatalogEntry) {
        val obj = JSONObject().apply {
            put("canonicalModel", value.canonicalModel)
            put("imageHint", value.imageHint)
            put("imageUrl", value.imageUrl)
            put("productUrl", value.productUrl)
            put("driverUrl", value.driverUrl)
            put("source", if (value.source == "ONLINE") "ONLINE_CACHE" else value.source)
            put("confidence", value.confidence)
            put("vendorProfile", value.vendorProfile)
            put("notes", value.notes)
        }
        prefs.edit().putString(key, obj.toString()).apply()
    }
}

