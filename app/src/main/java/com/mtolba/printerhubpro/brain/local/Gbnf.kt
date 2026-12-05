package com.mtolba.printerhubpro.brain.local

/**
 * Builds GBNF grammars for closed, enum-only JSON answers, so the model can only emit values the
 * app already knows. Keys keep a fixed order. Values are restricted to a safe charset so a
 * grammar can never be changed by data.
 */
object Gbnf {
    private val SAFE = Regex("[A-Za-z0-9_.-]{1,64}")

    private fun check(s: String): String {
        require(SAFE.matches(s)) { "unsafe grammar token" }
        return s
    }

    private fun lit(s: String) = "\"\\\"" + check(s) + "\\\"\""

    sealed interface Field {
        val key: String
    }

    /** `"key": "one of values"` */
    data class Choice(override val key: String, val values: List<String>) : Field

    /** `"key": ["v", "v"]` with 0..maxItems items. */
    data class Choices(override val key: String, val values: List<String>, val maxItems: Int) : Field

    /** `"key": 7` with 1 or 2 digits, first digit not zero. Range is checked by the decoder. */
    data class SmallInt(override val key: String) : Field

    /**
     * `,"key":true`, written exactly like that (no spaces), present or absent. It is an optional tail, so
     * it must come after every other field, and an object without it stays a valid answer.
     */
    data class OptionalTrue(override val key: String) : Field

    fun obj(vararg fields: Field): String {
        require(fields.isNotEmpty())
        val firstTail = fields.indexOfFirst { it is OptionalTrue }.let { if (it < 0) fields.size else it }
        require(firstTail > 0 && fields.drop(firstTail).all { it is OptionalTrue }) { "optional fields go last" }
        val sb = StringBuilder()
        val body = fields.take(firstTail).mapIndexed { i, f -> "ws " + lit(f.key) + " ws \":\" ws v$i" }.joinToString(" ws \",\" ")
        val tail = fields.drop(firstTail).joinToString("") { " (\",\\\"" + check(it.key) + "\\\":true\")?" }
        sb.append("root ::= \"{\" ").append(body).append(tail).append(" ws \"}\"\n")
        fields.take(firstTail).forEachIndexed { i, f ->
            when (f) {
                is Choice -> {
                    require(f.values.isNotEmpty())
                    sb.append("v$i ::= ").append(f.values.joinToString(" | ") { lit(it) }).append('\n')
                }
                is OptionalTrue -> error("unreachable")
                is SmallInt -> sb.append("v$i ::= [1-9] [0-9]?\n")
                is Choices -> {
                    require(f.values.isNotEmpty() && f.maxItems in 1..8)
                    sb.append("i$i ::= ").append(f.values.joinToString(" | ") { lit(it) }).append('\n')
                    sb.append("v$i ::= \"[\" ws (i$i (ws \",\" ws i$i){0,").append(f.maxItems - 1)
                        .append("})? ws \"]\"\n")
                }
            }
        }
        sb.append("ws ::= [ \\t\\n]{0,4}\n")
        return sb.toString()
    }
}
