package com.mtolba.printerhubpro.core.image

import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.Executor

/**
 * The printer photo frame's host half (46.4's contract).
 *
 * Dart owns the frame, the choice of what to show and the caption. This file owns look-up, fetch, cache and the
 * recorded provenance. The split exists for one practical reason: a cached photo has to render with no network at
 * all, so the answer for a printer seen before must come off the device.
 *
 * The model the printer reported is the only authority. A photograph of a different model is worse than the
 * app's own family drawing, so every acceptance below is a tie to the model string the device gave us, and the
 * string that did the tying is recorded and shown with the photo.
 */

/** What the screen asks for. [familyKey] is passed through untouched; the host does not second-guess Dart's family. */
data class PrinterImageRequest(
    val printerId: String,
    val vendor: String,
    val model: String,
    val familyKey: String,
    val allowNetwork: Boolean
)

/** One stored entry. Every provenance field is required: an entry missing any of them is dropped when read. */
data class PrinterImageEntry(
    val modelKey: String,
    val bytes: ByteArray,
    val mimeType: String,
    val sourceUrl: String,
    val sourceTitle: String,
    val tiedBy: String,
    val licence: String,
    val checkedAt: String,
    val lastUsedAt: Long
) {
    fun hasFullProvenance(): Boolean =
        sourceUrl.isNotBlank() && sourceTitle.isNotBlank() && tiedBy.isNotBlank() && checkedAt.isNotBlank()

    override fun equals(other: Any?): Boolean =
        other is PrinterImageEntry && modelKey == other.modelKey && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = modelKey.hashCode() * 31 + bytes.contentHashCode()
}

/**
 * The answer. [status] is `photo` or `none`, and `none` is a normal answer: the screen keeps its drawing and
 * nothing else changes.
 */
data class PrinterImageAnswer(
    val status: String,
    val modelKey: String,
    val imagePath: String? = null,
    val mimeType: String? = null,
    val sourceUrl: String? = null,
    val sourceTitle: String? = null,
    val tiedBy: String? = null,
    val licence: String? = null,
    val checkedAt: String? = null,
    val stale: Boolean = false,
    /**
     * Why there is no photograph, when [status] is `none`. An absence is a state with a name, never an empty
     * string: "the catalogue holds nothing for this model" and "the catalogue could not be reached" are
     * different sentences and the frame has to be able to say both.
     */
    val absent: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "status" to status,
        "imagePath" to imagePath,
        "mimeType" to mimeType,
        "sourceUrl" to sourceUrl,
        "sourceTitle" to sourceTitle,
        "tiedBy" to tiedBy,
        "licence" to licence,
        "checkedAt" to checkedAt,
        "stale" to stale,
        "absent" to absent,
        "modelKey" to modelKey
    )

    companion object {
        /** The catalogue was asked and holds nothing for this model. */
        const val ABSENT_NO_CANDIDATE = "noCandidate"

        /** The catalogue could not be reached, so nothing was asked. Not the same sentence as [ABSENT_NO_CANDIDATE]. */
        const val ABSENT_UNREACHABLE = "unreachable"

        /** An answer was found and refused: wrong model, wrong format, too small, off-domain redirect. */
        const val ABSENT_REFUSED = "refused"

        /** Cache only, and nothing cached: the host did not look, so it cannot say the catalogue is empty. */
        const val ABSENT_NOT_LOOKED_UP = "notLookedUp"

        fun none(modelKey: String, absent: String) =
            PrinterImageAnswer(status = "none", modelKey = modelKey, absent = absent)
    }
}

/** A page the look-up found, before the fetch. [isVendorDomain] is decided by the source, not by the page. */
data class PrinterImageCandidate(
    val pageUrl: String,
    val vendorDomain: String,
    /** The licence the source states for the image, or blank when it states none. Never invented. */
    val licence: String = ""
)

/** The device's own embedded web server. Asked first: it is the printer describing itself. */
interface PrinterImageDeviceSource {
    fun candidateFor(vendor: String, model: String): PrinterImageCandidate?
}

/** The curated catalog's per-model candidate page, handed in with its tying strings already checked by the caller. */
interface PrinterImageCuratedSource {
    fun candidateFor(vendor: String, model: String, familyKey: String): PrinterImageCandidate?
}

/** The result of one HTTP GET, already bounded. */
data class PrinterImageFetchResult(
    val finalUrl: String,
    val contentType: String,
    val body: ByteArray,
    val pageText: String,
    val pageTitle: String
)

interface PrinterImageFetch {
    fun get(url: String, vendorDomain: String): PrinterImageFetchResult
}

object PrinterImageRules {
    const val MIN_SHORT_SIDE = 400
    const val MAX_BYTES = 5L * 1024L * 1024L
    const val TIMEOUT_MS = 6000
    const val STALE_AFTER_DAYS = 30L

    private val ACCEPTED_MIME = setOf("image/jpeg", "image/png", "image/webp")

    /** `vendor|model`, lower-cased and whitespace-collapsed. The cache key, and the tie the whole file rests on. */
    fun modelKey(vendor: String, model: String): String =
        normalise(vendor) + "|" + normalise(model)

    private fun normalise(value: String): String =
        value.trim().lowercase().replace(Regex("\\s+"), " ")

    /** https only, and a redirect that leaves the accepted domain is refused. */
    fun urlAllowed(url: String, vendorDomain: String): Boolean {
        val parsed = runCatching { URI(url) }.getOrNull() ?: return false
        if (!parsed.scheme.equals("https", true)) return false
        val host = parsed.host?.lowercase() ?: return false
        if (vendorDomain.isBlank()) return true
        val domain = vendorDomain.trim().lowercase().removePrefix("www.")
        return host == domain || host == "www.$domain" || host.endsWith(".$domain")
    }

    fun onVendorDomain(url: String, vendorDomain: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return false
        val domain = vendorDomain.trim().lowercase().removePrefix("www.")
        if (domain.isBlank()) return false
        return host == domain || host == "www.$domain" || host.endsWith(".$domain")
    }

    /**
     * The mime type the bytes actually are, or null. The served content type is a claim; the bytes are the fact,
     * and SVG, AVIF and everything else outside the three accepted formats is refused by both.
     */
    fun sniffMime(bytes: ByteArray): String? {
        if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) return "image/jpeg"
        if (bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) return "image/png"
        if (bytes.size >= 12 && bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "RIFF" &&
            bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) == "WEBP"
        ) return "image/webp"
        return null
    }

    fun mimeAccepted(servedContentType: String, bytes: ByteArray): String? {
        val served = servedContentType.substringBefore(';').trim().lowercase()
        if (served !in ACCEPTED_MIME) return null
        val sniffed = sniffMime(bytes) ?: return null
        return if (sniffed == served) sniffed else null
    }

    /** Width and height read out of the bytes, with no Bitmap and no decode, so this is testable off-device. */
    fun dimensions(bytes: ByteArray): Pair<Int, Int>? = when (sniffMime(bytes)) {
        "image/png" -> pngDimensions(bytes)
        "image/jpeg" -> jpegDimensions(bytes)
        "image/webp" -> webpDimensions(bytes)
        else -> null
    }

    fun shortSideAtLeast(bytes: ByteArray, minimum: Int = MIN_SHORT_SIDE): Boolean {
        val (w, h) = dimensions(bytes) ?: return false
        return minOf(w, h) >= minimum
    }

    /**
     * The exact string that ties this page to the model the printer reported, or null.
     *
     * A whole token of the model that carries a digit must appear in the page's own text or title, and off the
     * vendor's own domain the vendor's own string must appear as whole words as well. Anything less is rejected,
     * including a first hit that looks right.
     */
    fun tieString(pageText: String, pageTitle: String, vendor: String, model: String, vendorDomain: String, pageUrl: String): String? {
        val haystack = pageText + "\n" + pageTitle
        val token = wholeTokenOf(model, haystack) ?: return null
        if (onVendorDomain(pageUrl, vendorDomain)) return token
        val vendorWord = wholeWordsOf(vendor, haystack) ?: return null
        return "$token + $vendorWord"
    }

    /** The model's own token as it appears on the page, matched as a whole token and never as a prefix. */
    private fun wholeTokenOf(model: String, haystack: String): String? {
        val tokens = Regex("[A-Za-z0-9][A-Za-z0-9-]*").findAll(model)
            .map { it.value.trimEnd('-') }
            .filter { it.length >= 3 && it.any { c -> c.isDigit() } }
            .toList()
        if (tokens.isEmpty()) return null
        for (token in tokens) {
            val found = Regex("(?<![A-Za-z0-9])" + Regex.escape(token) + "(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)
                .find(haystack)
            if (found != null) return found.value
        }
        return null
    }

    /** Every word of the vendor's own string, each matched as a whole word. "Canon" does not match "Canonical". */
    private fun wholeWordsOf(vendor: String, haystack: String): String? {
        val words = vendor.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        for (word in words) {
            val found = Regex("(?<![A-Za-z0-9])" + Regex.escape(word) + "(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)
                .find(haystack)
            if (found == null) return null
        }
        return vendor.trim()
    }

    private fun pngDimensions(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 24) return null
        val w = readInt(bytes, 16)
        val h = readInt(bytes, 20)
        return if (w > 0 && h > 0) w to h else null
    }

    private fun readInt(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)

    private fun jpegDimensions(bytes: ByteArray): Pair<Int, Int>? {
        var i = 2
        while (i + 9 < bytes.size) {
            if (bytes[i].toInt() and 0xFF != 0xFF) { i++; continue }
            val marker = bytes[i + 1].toInt() and 0xFF
            if (marker == 0xD8 || marker == 0xD9 || marker in 0xD0..0xD7) { i += 2; continue }
            val length = ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
            val isSof = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (isSof) {
                val h = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
                val w = ((bytes[i + 7].toInt() and 0xFF) shl 8) or (bytes[i + 8].toInt() and 0xFF)
                return if (w > 0 && h > 0) w to h else null
            }
            if (length <= 0) return null
            i += 2 + length
        }
        return null
    }

    private fun webpDimensions(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 30) return null
        val chunk = bytes.copyOfRange(12, 16).toString(Charsets.US_ASCII)
        return when (chunk) {
            "VP8 " -> {
                val w = ((bytes[26].toInt() and 0xFF) or ((bytes[27].toInt() and 0xFF) shl 8)) and 0x3FFF
                val h = ((bytes[28].toInt() and 0xFF) or ((bytes[29].toInt() and 0xFF) shl 8)) and 0x3FFF
                if (w > 0 && h > 0) w to h else null
            }
            "VP8L" -> {
                val b = 21
                val w = (((bytes[b + 1].toInt() and 0xFF) and 0x3F) shl 8 or (bytes[b].toInt() and 0xFF)) + 1
                val h = ((((bytes[b + 3].toInt() and 0xFF) and 0x0F) shl 10) or
                    ((bytes[b + 2].toInt() and 0xFF) shl 2) or (((bytes[b + 1].toInt() and 0xFF) and 0xC0) shr 6)) + 1
                w to h
            }
            "VP8X" -> {
                val w = 1 + ((bytes[24].toInt() and 0xFF) or ((bytes[25].toInt() and 0xFF) shl 8) or ((bytes[26].toInt() and 0xFF) shl 16))
                val h = 1 + ((bytes[27].toInt() and 0xFF) or ((bytes[28].toInt() and 0xFF) shl 8) or ((bytes[29].toInt() and 0xFF) shl 16))
                w to h
            }
            else -> null
        }
    }
}

/**
 * App-private store, capped at 20 MB, least-recently-used pruned. One `<hash>.img` beside one `<hash>.meta` of
 * plain `key=value` lines: no JSON parser is needed to read a photo back, so the read path cannot fail on a format.
 */
class PrinterImageStore(private val dir: File, private val maxBytes: Long = 20L * 1024L * 1024L) {

    private fun base(modelKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(modelKey.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun imageFile(modelKey: String): File = File(dir, base(modelKey) + ".img")
    private fun metaFile(modelKey: String): File = File(dir, base(modelKey) + ".meta")

    /** Null on a miss, and null for an entry missing any provenance field - such an entry is dropped, not returned. */
    fun read(modelKey: String): PrinterImageEntry? {
        val meta = metaFile(modelKey)
        val img = imageFile(modelKey)
        if (!meta.isFile || !img.isFile) return null
        val fields = meta.readLines().mapNotNull { line ->
            val at = line.indexOf('=')
            if (at <= 0) null else line.substring(0, at) to line.substring(at + 1)
        }.toMap()
        val entry = PrinterImageEntry(
            modelKey = fields["modelKey"] ?: modelKey,
            bytes = img.readBytes(),
            mimeType = fields["mimeType"].orEmpty(),
            sourceUrl = fields["sourceUrl"].orEmpty(),
            sourceTitle = fields["sourceTitle"].orEmpty(),
            tiedBy = fields["tiedBy"].orEmpty(),
            licence = fields["licence"].orEmpty(),
            checkedAt = fields["checkedAt"].orEmpty(),
            lastUsedAt = fields["lastUsedAt"]?.toLongOrNull() ?: 0L
        )
        if (!entry.hasFullProvenance()) {
            drop(modelKey)
            return null
        }
        return entry
    }

    fun write(entry: PrinterImageEntry): File {
        dir.mkdirs()
        val img = imageFile(entry.modelKey)
        img.writeBytes(entry.bytes)
        metaFile(entry.modelKey).writeText(
            listOf(
                "modelKey=" + entry.modelKey,
                "mimeType=" + entry.mimeType,
                "sourceUrl=" + entry.sourceUrl,
                "sourceTitle=" + entry.sourceTitle,
                "tiedBy=" + entry.tiedBy,
                "licence=" + entry.licence,
                "checkedAt=" + entry.checkedAt,
                "lastUsedAt=" + entry.lastUsedAt
            ).joinToString("\n")
        )
        prune()
        return img
    }

    fun touch(modelKey: String, at: Long) {
        val meta = metaFile(modelKey)
        if (!meta.isFile) return
        val lines = meta.readLines().filterNot { it.startsWith("lastUsedAt=") }
        meta.writeText((lines + "lastUsedAt=$at").joinToString("\n"))
    }

    fun drop(modelKey: String) {
        imageFile(modelKey).delete()
        metaFile(modelKey).delete()
    }

    /** Least-recently-used first until the total fits the cap. */
    fun prune() {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        val total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        val byEntry = files.filter { it.name.endsWith(".meta") }
            .map { meta -> meta to (meta.readLines().firstOrNull { it.startsWith("lastUsedAt=") }
                ?.substringAfter('=')?.toLongOrNull() ?: meta.lastModified()) }
            .sortedBy { it.second }
        var current = total
        for ((meta, _) in byEntry) {
            if (current <= maxBytes) break
            val img = File(dir, meta.name.removeSuffix(".meta") + ".img")
            current -= meta.length() + img.length()
            img.delete()
            meta.delete()
        }
    }
}

/**
 * Look-up, fetch and store, in that order, with the cache in front of all of it.
 *
 * [resolve] never opens a socket when [PrinterImageRequest.allowNetwork] is false, and a refresh that fails leaves
 * the photo that is already on disk exactly where it was.
 */
class PrinterImageResolver(
    private val store: PrinterImageStore,
    private val deviceSource: PrinterImageDeviceSource? = null,
    private val curatedSource: PrinterImageCuratedSource? = null,
    private val fetch: PrinterImageFetch? = null,
    private val background: Executor? = null,
    private val now: () -> Long = System::currentTimeMillis
) {

    fun resolve(request: PrinterImageRequest): PrinterImageAnswer {
        val key = PrinterImageRules.modelKey(request.vendor, request.model)
        val cached = store.read(key)
        if (cached != null) {
            store.touch(key, now())
            val stale = isStale(cached.checkedAt)
            if (stale && request.allowNetwork) refreshLater(request)
            return answerFor(cached, stale)
        }
        if (!request.allowNetwork) return PrinterImageAnswer.none(key, PrinterImageAnswer.ABSENT_NOT_LOOKED_UP)
        val outcome = fetchAndAccept(request)
        if (outcome.entry == null) return PrinterImageAnswer.none(key, outcome.absent)
        return answerFor(outcome.entry, false)
    }

    /** The user asked again, or the frame is showing a stale entry: may use the network. */
    fun refresh(request: PrinterImageRequest): PrinterImageAnswer {
        val key = PrinterImageRules.modelKey(request.vendor, request.model)
        val outcome = fetchAndAccept(request)
        if (outcome.entry != null) return answerFor(outcome.entry, false)
        val cached = store.read(key)
        return if (cached != null) answerFor(cached, isStale(cached.checkedAt)) else PrinterImageAnswer.none(key, outcome.absent)
    }

    private fun refreshLater(request: PrinterImageRequest) {
        val executor = background ?: return
        runCatching { executor.execute { runCatching { refresh(request) } } }
    }

    private fun answerFor(entry: PrinterImageEntry, stale: Boolean): PrinterImageAnswer = PrinterImageAnswer(
        status = "photo",
        modelKey = entry.modelKey,
        imagePath = store.imageFile(entry.modelKey).absolutePath,
        mimeType = entry.mimeType,
        sourceUrl = entry.sourceUrl,
        sourceTitle = entry.sourceTitle,
        tiedBy = entry.tiedBy,
        licence = entry.licence.ifBlank { null },
        checkedAt = entry.checkedAt,
        stale = stale
    )

    /** An entry, or the name of the state that stopped it. */
    private class LookUp(val entry: PrinterImageEntry?, val absent: String)

    private fun fetchAndAccept(request: PrinterImageRequest): LookUp {
        val fetcher = fetch ?: return LookUp(null, PrinterImageAnswer.ABSENT_UNREACHABLE)
        val key = PrinterImageRules.modelKey(request.vendor, request.model)
        val candidates = buildList {
            deviceSource?.candidateFor(request.vendor, request.model)?.let { add(it) }
            curatedSource?.candidateFor(request.vendor, request.model, request.familyKey)?.let { add(it) }
        }
        if (candidates.isEmpty()) return LookUp(null, PrinterImageAnswer.ABSENT_NO_CANDIDATE)
        for (candidate in candidates) {
            // The page may sit off the vendor's domain (a CDN, the device's own server); the tie below decides
            // whether it may be shown. What is bounded here is the transport: https, and a redirect that leaves
            // the domain the page was accepted under.
            val guardDomain = candidate.vendorDomain.ifBlank {
                runCatching { java.net.URI(candidate.pageUrl).host }.getOrNull().orEmpty()
            }
            if (!PrinterImageRules.urlAllowed(candidate.pageUrl, guardDomain)) continue
            val result = runCatching { fetcher.get(candidate.pageUrl, guardDomain) }.getOrNull() ?: continue
            if (!PrinterImageRules.urlAllowed(result.finalUrl, guardDomain)) continue
            if (result.body.size > PrinterImageRules.MAX_BYTES || result.body.isEmpty()) continue
            val mime = PrinterImageRules.mimeAccepted(result.contentType, result.body) ?: continue
            if (!PrinterImageRules.shortSideAtLeast(result.body)) continue
            val tiedBy = PrinterImageRules.tieString(
                result.pageText, result.pageTitle, request.vendor, request.model, candidate.vendorDomain, result.finalUrl
            ) ?: continue
            val entry = PrinterImageEntry(
                modelKey = key,
                bytes = result.body,
                mimeType = mime,
                sourceUrl = result.finalUrl,
                sourceTitle = result.pageTitle.trim().ifBlank { return LookUp(null, PrinterImageAnswer.ABSENT_REFUSED) },
                tiedBy = tiedBy,
                licence = candidate.licence,
                checkedAt = isoDate(now()),
                lastUsedAt = now()
            )
            store.write(entry)
            return LookUp(entry, "")
        }
        return LookUp(null, PrinterImageAnswer.ABSENT_REFUSED)
    }

    fun isStale(checkedAt: String): Boolean {
        val parsed = runCatching { java.time.Instant.parse(checkedAt) }.getOrNull() ?: return true
        val ageDays = (now() - parsed.toEpochMilli()) / 86_400_000L
        return ageDays >= PrinterImageRules.STALE_AFTER_DAYS
    }

    private fun isoDate(millis: Long): String = java.time.Instant.ofEpochMilli(millis).toString()
}
