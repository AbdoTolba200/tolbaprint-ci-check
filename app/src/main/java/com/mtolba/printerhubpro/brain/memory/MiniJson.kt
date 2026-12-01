package com.mtolba.printerhubpro.brain.memory

/** Tiny JSON writer (no org.json, which is stubbed in JVM unit tests). Output only. */
object MiniJson {
    fun str(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    fun obj(vararg pairs: Pair<String, String>): String =
        pairs.joinToString(",", "{", "}") { str(it.first) + ":" + it.second }

    fun arr(items: List<String>): String = items.joinToString(",", "[", "]")
    fun num(n: Number): String = n.toString()
    fun bool(b: Boolean): String = if (b) "true" else "false"
}
