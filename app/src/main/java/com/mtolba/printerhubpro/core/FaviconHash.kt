package com.mtolba.printerhubpro.core

import java.security.MessageDigest
import java.util.Locale

/**
 * §51.7: the favicon hash as an additional indicator. A device's icon is the same bytes across a
 * vendor's whole family, so its digest names the vendor even when the page title says nothing.
 *
 * Three rules, and the third is the one that matters:
 *
 *  * The digest is computed from the bytes the device actually served, never from a URL or a
 *    file name.
 *  * The vendor comes from the catalog table, never from the hash itself. This file ships no
 *    hashes: [FaviconCatalog.EMPTY] is empty until the catalog asset carries real ones.
 *  * An empty or absent catalog resolves nothing, so no evidence is produced and the UI shows
 *    nothing. A hash nobody recognises is not a weak signal - it is no signal.
 *
 * Kept free of android.* so the parse, the lookup and the digest are unit-testable on the JVM.
 */
object FaviconHash {

    /** The digest the catalog matches on, lowercase hex, or "" for empty bytes. */
    fun sha256(bytes: ByteArray): String = digest("SHA-256", bytes)

    /** Some catalogs only carry the shorter digest; both are computed from the same bytes. */
    fun md5(bytes: ByteArray): String = digest("MD5", bytes)

    private fun digest(algorithm: String, bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val hash = MessageDigest.getInstance(algorithm).digest(bytes)
        val out = StringBuilder(hash.size * 2)
        for (byte in hash) {
            val value = byte.toInt() and 0xFF
            out.append(HEX[value ushr 4]).append(HEX[value and 0x0F])
        }
        return out.toString()
    }

    private const val HEX = "0123456789abcdef"
}

/** One row of the catalog asset: a vendor icon and the digests that identify it. */
data class FaviconEntry(
    val vendor: String,
    val family: String,
    val md5: String,
    val sha256: String
) {
    val hasDigest: Boolean
        get() = (md5.length == 32 && md5.all { it.isHex() }) ||
            (sha256.length == 64 && sha256.all { it.isHex() })
}

/** What a matched icon proves: the vendor, the family when the entry names one, and the digest. */
data class FaviconMatch(val vendor: String, val family: String, val digest: String)

/**
 * §51.7: the favicon table, read from the catalog asset.
 *
 * The asset is a JSON object with an `entries` array; each entry names a vendor, optionally a
 * model family, and the md5 and/or sha256 digest of the icon that vendor ships. This parser
 * accepts nothing it cannot verify: an entry with no vendor or with no well-formed digest is
 * skipped, and a malformed document is an empty table rather than a partial one.
 *
 * No hashes are invented anywhere in this file. Until the asset carries real ones, [EMPTY] is
 * what the app has, and an empty table matches nothing.
 */
class FaviconCatalog(val entries: List<FaviconEntry>) {

    val isEmpty: Boolean get() = entries.isEmpty()

    /** The entry whose digest matches, or null. The sha256 match is tried first. */
    fun lookup(sha256: String = "", md5: String = ""): FaviconMatch? {
        if (entries.isEmpty()) return null
        val sha = sha256.trim().lowercase(Locale.US)
        val shorter = md5.trim().lowercase(Locale.US)
        if (sha.isNotBlank()) {
            entries.firstOrNull { it.sha256.equals(sha, ignoreCase = true) }?.let { entry ->
                return FaviconMatch(entry.vendor, entry.family, sha)
            }
        }
        if (shorter.isNotBlank()) {
            entries.firstOrNull { it.md5.equals(shorter, ignoreCase = true) }?.let { entry ->
                return FaviconMatch(entry.vendor, entry.family, shorter)
            }
        }
        return null
    }

    /** The entry that matches these icon bytes, or null when nothing does. */
    fun lookupBytes(bytes: ByteArray): FaviconMatch? {
            if (entries.isEmpty() || bytes.isEmpty()) return null
        return lookup(sha256 = FaviconHash.sha256(bytes), md5 = FaviconHash.md5(bytes))
    }

    companion object {
        /** The table the app has when the catalog asset is missing or carries nothing. */
        val EMPTY = FaviconCatalog(emptyList())

        /**
         * Parses the catalog asset. Anything malformed yields [EMPTY]: a table half-read is
         * worse than no table, because it would resolve some icons and silently drop others.
         */
        fun parse(json: String): FaviconCatalog {
            if (json.isBlank()) return EMPTY
            val root = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return EMPTY
            val array = root.optJSONArray("entries") ?: return EMPTY
            val parsed = ArrayList<FaviconEntry>(array.length())
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val vendor = item.optString("vendor").trim()
                if (vendor.isBlank()) continue
                val entry = FaviconEntry(
                    vendor = vendor,
                    family = item.optString("family").trim(),
                    md5 = item.optString("md5").trim().lowercase(Locale.US),
                    sha256 = item.optString("sha256").trim().lowercase(Locale.US)
                )
                if (!entry.hasDigest) continue
                parsed += entry
            }
            return if (parsed.isEmpty()) EMPTY else FaviconCatalog(parsed)
        }
    }
}

private fun Char.isHex(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
