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
        // The database names some faults with a qualifier the page puts in the cause instead:
        // "Cover is Open (front cover)" is the page's "Cover is Open", whose cause says which cover. Dropping the
        // parenthetical finds that entry, and its cause names the part, so the step still says which cover to close.
        // It is not a nearest match: every word that remains still has to be on the page.
        val qualifier = tokens(HtmlText.norm(parenthetical.find(key)?.value ?: ""))
        val plain = HtmlText.norm(key.replace(parenthetical, " ")).removePrefix("error ")
        for (candidate in listOf(k, plain).distinct()) {
            if (candidate.isEmpty()) continue
            val hits = exact(entries, candidate).ifEmpty { byLabel(entries, candidate) }
                .ifEmpty { byDetail(entries, candidate) }
            if (hits.isNotEmpty()) return narrowToQualifier(hits, qualifier)
        }
        return emptyList()
    }

    private val parenthetical = Regex("\\([^)]*\\)")

    private fun exact(entries: List<DocEntry>, key: String): List<DocEntry> =
        entries.filter { HtmlText.norm(it.label).removePrefix("error ") == key }

    private fun byLabel(entries: List<DocEntry>, key: String): List<DocEntry> {
        val keyTokens = tokens(key)
        if (keyTokens.isEmpty()) return emptyList()
        return entries.filter { e -> keyTokens.all { it in tokens(HtmlText.norm(e.label)) } }
    }

    private fun byDetail(entries: List<DocEntry>, key: String): List<DocEntry> {
        val keyTokens = tokens(key)
        if (keyTokens.isEmpty()) return emptyList()
        return entries.filter { e ->
            val detail = HtmlText.norm(e.labelDetail)
            detail.isNotEmpty() && keyTokens.all { it in tokens(detail) }
        }
    }

    /**
     * When the database's qualifier picked the entry ("(fuser cover)" among two "Cover is Open" rows), keep only the
     * entries whose own words carry that qualifier. If none does, all hits stay: the page did not distinguish them, and
     * showing both beats showing the wrong one.
     */
    private fun narrowToQualifier(hits: List<DocEntry>, qualifier: Set<String>): List<DocEntry> {
        if (qualifier.isEmpty() || hits.size <= 1) return hits
        val narrowed = hits.filter { e ->
            val words = tokens(HtmlText.norm(e.label + " " + e.labelDetail + " " + e.causes.joinToString(" ") { it.cause ?: "" }))
            qualifier.all { it in words }
        }
        return narrowed.ifEmpty { hits }
    }

    private fun tokens(normalised: String): Set<String> =
        normalised.split(' ').filter { it.isNotEmpty() }.map { synonyms[it] ?: it }.toSet()
}
