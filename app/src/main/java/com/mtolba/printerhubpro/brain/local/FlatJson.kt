package com.mtolba.printerhubpro.brain.local

/**
 * Strict reader for the one JSON shape the model is allowed to produce: a flat object whose values are
 * plain strings (no escapes), small integers, the literal true, or arrays of plain strings. Anything else returns null.
 * Written by hand so it runs in plain JVM unit tests (android.jar's org.json is stubbed there) and so it
 * rejects duplicates and trailing text instead of guessing.
 */
object FlatJson {
    fun parse(text: String): Map<String, Any>? {
        val s = text.trim()
        if (s.length < 2 || s.first() != '{' || s.last() != '}') return null
        val out = LinkedHashMap<String, Any>()
        var i = 1
        fun skipWs() { while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\t')) i++ }
        fun str(): String? {
            if (i >= s.length || s[i] != '"') return null
            val start = ++i
            while (i < s.length && s[i] != '"') {
                if (s[i] == '\\' || s[i] < ' ') return null
                i++
            }
            if (i >= s.length) return null
            return s.substring(start, i++)
        }
        skipWs()
        if (s[i] == '}') return if (i == s.length - 1) out else null
        while (true) {
            skipWs()
            val key = str() ?: return null
            skipWs()
            if (i >= s.length || s[i] != ':') return null
            i++
            skipWs()
            if (i >= s.length) return null
            val value: Any = when {
                s[i] == '"' -> str() ?: return null
                s[i] == '[' -> {
                    i++
                    val items = ArrayList<String>()
                    skipWs()
                    if (i < s.length && s[i] == ']') {
                        i++
                    } else {
                        while (true) {
                            skipWs()
                            items.add(str() ?: return null)
                            skipWs()
                            if (i >= s.length) return null
                            if (s[i] == ',') { i++; continue }
                            if (s[i] == ']') { i++; break }
                            return null
                        }
                    }
                    items
                }
                s.startsWith("true", i) -> { i += 4; true }
                s[i] in '0'..'9' -> {
                    val start = i
                    while (i < s.length && s[i] in '0'..'9') i++
                    if (i - start > 4) return null
                    s.substring(start, i).toInt()
                }
                else -> return null
            }
            if (out.put(key, value) != null) return null
            skipWs()
            if (i >= s.length) return null
            if (s[i] == ',') { i++; continue }
            if (s[i] == '}') return if (i == s.length - 1) out else null
            return null
        }
    }
}
