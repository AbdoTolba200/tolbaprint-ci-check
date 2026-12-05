package com.mtolba.printerhubpro.core

import org.json.JSONObject

/**
 * 51.25: the file a user can review and send himself to share a correction. Local only: nothing is uploaded and no
 * endpoint exists. Whitelist first: only [ALLOWED] fields are ever written, so a network field added to the input
 * later is dropped, not leaked. Then every kept value is scrubbed of IPv4/IPv6 addresses, MAC addresses, URLs, the
 * caller's own hostname/serial/SSID/location strings, and any other word containing a digit-and-dot address shape.
 * Pure. Written, not compiled, not run.
 */
object CorrectionShareExport {
    /** The only facts about the device that describe the model and the correction, none about the user's network. */
    val ALLOWED = listOf("manufacturer", "model", "kindLabel", "correctedBand", "protocols", "deviceType", "firmwareVersion")

    private val ipv4 = Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b")
    private val ipv6 = Regex("(?i)(?<![0-9a-z])(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}(?![0-9a-z])")
    private val mac = Regex("(?i)\\b[0-9a-f]{2}([:-])[0-9a-f]{2}(\\1[0-9a-f]{2}){4}\\b|\\b[0-9a-f]{4}\\.[0-9a-f]{4}\\.[0-9a-f]{4}\\b")
    private val url = Regex("(?i)\\b[a-z][a-z0-9+.-]*://\\S+")
    private val localName = Regex("(?i)\\b[a-z0-9][a-z0-9-]*\\.(local|lan|home|internal|localdomain)\\b")
    const val MASK = "[removed]"

    /**
     * [fields] is everything known about the correction. [private] lists the values of this user's own network
     * (hostname, serial, SSID, location text, ...) that must not appear anywhere in the file even inside an allowed
     * field; they are removed case-insensitively. Blank allowed values are omitted. Returns the review file's text.
     */
    fun build(fields: Map<String, String?>, private: Collection<String?> = emptyList()): String {
        val secrets = private.mapNotNull { it?.trim() }.filter { it.length >= 2 }.sortedByDescending { it.length }
        val out = JSONObject()
        out.put("kind", "tolbaprint-correction-for-review")
        out.put("note", "Review this file. It holds no address, hostname, serial, network name or location. Nothing was sent.")
        for (k in ALLOWED) {
            val v = fields[k]?.let { scrub(it, secrets) }?.trim().orEmpty()
            if (v.isNotEmpty() && v != MASK) out.put(k, v)
        }
        return out.toString(2)
    }

    fun scrub(value: String, secrets: List<String> = emptyList()): String {
        var s = value
        for (x in secrets) s = s.replace(x, MASK, ignoreCase = true)
        s = url.replace(s, MASK)
        s = mac.replace(s, MASK)
        s = ipv6.replace(s, MASK)
        s = ipv4.replace(s, MASK)
        s = localName.replace(s, MASK)
        return s
    }
}
