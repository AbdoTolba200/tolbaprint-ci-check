package com.mtolba.printerhubpro.faults.web

/** Turns the relative links a vendor manual uses into absolute ones. Nothing here invents a host: the base page supplies it. */
internal object Urls {
    /** Resolves [href] against [base]. Returns null for a non-http(s) scheme or a link that climbs above the host. */
    fun resolve(base: String, href: String): String? {
        val h = href.trim()
        if (h.isEmpty()) return null
        if (h.startsWith("http://") || h.startsWith("https://")) return h
        if (h.startsWith("#") || h.startsWith("javascript:") || h.startsWith("mailto:")) return null
        val schemeEnd = base.indexOf("://").let { if (it < 0) return null else it }
        val hostEnd = base.indexOf('/', schemeEnd + 3).let { if (it < 0) base.length else it }
        val origin = base.substring(0, hostEnd)
        val path = base.substring(hostEnd)
        val queryStart = path.indexOfFirst { it == '?' || it == '#' }
        val cleanPath = if (queryStart >= 0) path.substring(0, queryStart) else path
        val dir = cleanPath.substringBeforeLast('/', "")
        val merged = if (h.startsWith("/")) h else "$dir/$h"
        val out = ArrayList<String>()
        for (part in merged.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (out.isEmpty()) return null else out.removeAt(out.size - 1)
                else -> out += part
            }
        }
        if (out.isEmpty()) return null
        return origin + "/" + out.joinToString("/")
    }
}
