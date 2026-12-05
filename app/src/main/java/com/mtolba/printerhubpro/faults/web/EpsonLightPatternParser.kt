package com.mtolba.printerhubpro.faults.web

/**
 * Epson "Product Light Status": a two-column table, the lights that are lit or flashing on the left and the
 * condition with its solution on the right.
 *
 * This source is not matched by its prose. "The ink and paper lights are flashing simultaneously" and the database's
 * "ink+paper flashing simultaneously" say the same thing in different words, and a token match on prose would also
 * pull in neighbouring rows that share a word. So both sides are reduced to the same canonical form: a sorted list of
 * "light=state" pairs. Equality on that form is the match, which means a pattern either names exactly the lights the
 * page names or it does not match at all.
 *
 * The condition cell is prose: the first sentence names the condition, the rest say what to do. The first sentence
 * becomes the cause, the rest become steps. A cell with one sentence keeps it as the step, because in those rows the
 * sentence carries the action.
 */
internal object EpsonLightPatternParser : VendorDocParser {
    override val vendor = "epson"

    private val clause = Regex(
        "(?:the )?([a-z\\- ]+?) lights? (?:is|are) (on or flashing|flashing simultaneously|flashing alternately|flashing|on|off)",
        RegexOption.IGNORE_CASE
    )
    private val allLights = Regex("all (?:the )?lights are flashing", RegexOption.IGNORE_CASE)
    private val sentenceEnd = Regex("(?<=[.!?])\\s+")

    override fun parse(html: String): List<DocEntry>? {
        val table = HtmlText.elements(html, "table").firstOrNull { (_, b) ->
            HtmlText.text(b).contains("Light status") && HtmlText.text(b).contains("Condition")
        } ?: return null
        val entries = ArrayList<DocEntry>()
        for ((_, row) in HtmlText.elements(table.second, "tr")) {
            val cells = HtmlText.elements(row, "td")
            if (cells.size < 2) continue
            val label = HtmlText.text(cells[0].second)
            val condition = HtmlText.text(cells[1].second)
            if (label.isEmpty() || condition.isEmpty()) continue
            if (label.equals("Light status", true)) continue
            if (canonicalKey(label) == null) continue
            val sentences = condition.split(sentenceEnd).map { it.trim() }.filter { it.isNotEmpty() }
            val cause = if (sentences.size > 1) sentences.first() else null
            val steps = if (sentences.size > 1) sentences.drop(1) else sentences
            entries += DocEntry(label, cause ?: "", listOf(DocCause(cause, steps)))
        }
        return entries.ifEmpty { null }
    }

    /**
     * Canonical form of a light pattern, from either side: a page row ("The ink and paper lights are flashing
     * simultaneously") or a database key ("ink+paper flashing simultaneously"). Null when the text is not a light
     * pattern this parser understands, which is how a page row that is not a pattern gets skipped.
     */
    override fun canonicalKey(text: String): String? {
        val fromPage = fromPageRow(text)
        if (fromPage != null) return fromPage
        return fromKey(text)
    }

    private fun fromPageRow(text: String): String? {
        val t = HtmlText.text(text)
        if (allLights.containsMatchIn(t)) return "all=flashing"
        val pairs = ArrayList<String>()
        for (m in clause.findAll(t)) {
            val lights = splitLights(m.groupValues[1]) ?: return null
            val state = state(m.groupValues[2]) ?: return null
            for (light in lights) pairs += "$light=$state"
        }
        return canonical(pairs)
    }

    private fun fromKey(key: String): String? {
        val parts = key.lowercase().split('+').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val parsed = parts.map { part ->
            val found = stateOf(part)
            val lightPart = if (found == null) part else part.substring(0, part.length - found.second.length).trim()
            Triple(lightPart, found?.first, found?.second)
        }
        val inherited = parsed.mapNotNull { it.second }.lastOrNull() ?: return null
        val pairs = ArrayList<String>()
        for ((lightPart, ownState, _) in parsed) {
            val light = splitLights(lightPart) ?: return null
            if (light.size != 1) return null
            pairs += "${light.first()}=${ownState ?: inherited}"
        }
        return canonical(pairs)
    }

    /** "wi fi and wi fi direct" -> [wifi, wifi-direct]; anything that is not a light this table names -> null. */
    private fun splitLights(phrase: String): List<String>? {
        val out = ArrayList<String>()
        for (raw in phrase.split(" and ", ",")) {
            val name = HtmlText.norm(raw).removePrefix("the ")
                .replace("wi fi direct", "wifi-direct")
                .replace("wi fi", "wifi")
                .removeSuffix(" lights")
                .removeSuffix(" light")
                .replace(' ', '-')
            when (name) {
                "power", "ink", "paper", "wifi", "wifi-direct", "all" -> out += name
                "" -> Unit
                else -> return null
            }
        }
        return out.ifEmpty { null }
    }

    private fun state(phrase: String): String? = when (HtmlText.norm(phrase)) {
        "on" -> "on"
        "off" -> "off"
        "flashing" -> "flashing"
        "flashing simultaneously" -> "flashing-simultaneously"
        "flashing alternately" -> "flashing-alternately"
        "on or flashing" -> "on-or-flashing"
        else -> null
    }

    /** The state a database key part ends with, and the text of that state, so the light part can be cut off it. */
    private fun stateOf(part: String): Pair<String, String>? {
        val ordered = listOf(
            "flashing simultaneously" to "flashing-simultaneously",
            "flashing alternately" to "flashing-alternately",
            "on/flashing" to "on-or-flashing",
            "flashing" to "flashing",
            "on" to "on",
            "off" to "off"
        )
        for ((needle, value) in ordered) {
            if (part.endsWith(needle)) return value to needle
        }
        return null
    }

    private fun canonical(pairs: List<String>): String? {
        if (pairs.isEmpty()) return null
        return pairs.distinct().sorted().joinToString("|")
    }
}
