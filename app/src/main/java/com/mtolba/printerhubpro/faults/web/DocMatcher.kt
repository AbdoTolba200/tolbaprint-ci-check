package com.mtolba.printerhubpro.faults.web

/**
 * Finds the entries a fault key refers to.
 *
 * Three steps, in order: an exact normalised label match; a token match where every word of the key appears in the
 * label (this is what finds "No Paper" in "No Paper" and "Media Out" in "Media Out"); and a description match for
 * vendors whose page prints a description where the database has a name (Zebra lists "The printhead is over
 * temperature..." and has no "Printhead Over Temperature" heading).
 *
 * A description match can hit more than one entry, and that is correct rather than ambiguous: Zebra lists the same
 * "below operating temperature" description twice, once for a critical failure and once for a cold room, with
 * different remedies. Both come back, each with its own cause, and the app offers them in order.
 *
 * No match is no match. The matcher never returns the nearest entry, because a fix for another fault is worse than
 * telling the user the page does not cover this one.
 */
internal object DocMatcher {

    /** Vendor wording that differs from the database's name for the same alert. Kept tiny and explicit. */
    private val synonyms = mapOf("under" to "below", "over" to "above")

    fun match(entries: List<DocEntry>, key: String): List<DocEntry> {
        val k = HtmlText.norm(key).removePrefix("error ")
        if (k.isEmpty()) return emptyList()
        val exact = entries.filter { HtmlText.norm(it.label) == k || HtmlText.norm(it.label).removePrefix("error ") == k }
        if (exact.isNotEmpty()) return exact
        val keyTokens = tokens(k)
        val tokenHits = entries.filter { e -> keyTokens.isNotEmpty() && keyTokens.all { it in tokens(HtmlText.norm(e.label)) } }
        if (tokenHits.isNotEmpty()) return tokenHits
        return entries.filter { e ->
            val detail = HtmlText.norm(e.labelDetail)
            detail.isNotEmpty() && keyTokens.isNotEmpty() && keyTokens.all { it in tokens(detail) }
        }
    }

    private fun tokens(normalised: String): Set<String> =
        normalised.split(' ').filter { it.isNotEmpty() }.map { synonyms[it] ?: it }.toSet()
}
