package com.mtolba.printerhubpro.printing

/**
 * Row 32.5: what a refused send carries to the message layer, as machine values.
 *
 * [PrintSubmitGuard] decides whether a send is refused; this is the vocabulary of the refusal it hands back.
 * The rule the rest of this lane keeps applies here too: the reason is one key and every value sits beside it
 * in params, so a message layer never splits a string to find out what happened. The sentences themselves are
 * the message layer's, keyed by code; nothing here composes user-facing text.
 *
 * The shape is a flat map of strings, because that is what crosses the bridge:
 *
 *   reason = PLAN_INCOMPATIBLE
 *   params = findingCount, finding0Code, finding0<Name>…, finding1Code, finding1<Name>…
 *
 * `findingCount` says how many blocking findings there are; for each index `finding<i>Code` is the key of the
 * finding and every other `finding<i><name>` is a value that key carries. A value the printer did not report is
 * absent rather than empty, so "listed no sizes" and "listed A4" are different maps.
 *
 * Every `<name>` starts lowercase - mediaSize, supportedMediaSizes, tray, supportedTrays, max, requested,
 * colourPages, filePageSizes, paperSize - because the screen-side table keys them that way and a name that does
 * not match drops its value out of the sentence. The two halves met and did not match once already.
 *
 * Only blocking findings are here. A warning is not a refusal: it rides in the review's own findings list.
 */
object SubmitRefusalVocabulary {

    /** The reason a refused send carries. One key, no prefix, no composition. */
    const val REASON = "PLAN_INCOMPATIBLE"

    /**
     * What each code carries, in order. An empty list means the code alone decides the sentence - there is
     * nothing about this printer or this job that the message needs, so nothing is invented to fill a param.
     */
    val PARAMS: Map<String, List<String>> = linkedMapOf(
        // Blocking.
        "MEDIA_SIZE_UNSUPPORTED" to listOf("mediaSize", "supportedMediaSizes"),
        "TRAY_UNKNOWN" to listOf("tray", "supportedTrays"),
        "COLOUR_UNSUPPORTED" to emptyList(),
        "DUPLEX_UNSUPPORTED" to emptyList(),
        "FINISHING_UNSUPPORTED" to emptyList(),
        "COPIES_ABOVE_LIMIT" to listOf("max", "requested"),
        // Not blocking: listed so a reader can tell a missing entry from a code that carries nothing.
        "COLOUR_CONTENT_TO_MONO" to listOf("colourPages"),
        "FILE_SIZE_DIFFERS_FROM_PAPER" to listOf("filePageSizes", "paperSize")
    )

    /** The blocking codes this table must cover. */
    val BLOCKING: Set<String> = setOf(
        "MEDIA_SIZE_UNSUPPORTED",
        "TRAY_UNKNOWN",
        "COLOUR_UNSUPPORTED",
        "DUPLEX_UNSUPPORTED",
        "FINISHING_UNSUPPORTED",
        "COPIES_ABOVE_LIMIT"
    )

    /** Separator for a list value. A list is a machine value; the message layer chooses how to join it. */
    const val LIST_SEPARATOR = ","

    /**
     * The params for [findings], read back against the inputs that produced them.
     *
     * [findings] decides which codes are present and in what order; [settings], [caps] and [facts] are where the
     * values come from, because a finding carries its message and fix as text and those are the message layer's
     * to write. Only blocking findings are included.
     */
    fun params(
        findings: List<Incompatibility>,
        settings: PrintSettings,
        caps: PrinterCaps,
        facts: DocumentFacts
    ): Map<String, String> {
        val blocking = findings.filter { it.blocking }
        val out = linkedMapOf<String, String>()
        out["findingCount"] = blocking.size.toString()
        blocking.forEachIndexed { index, finding ->
            val prefix = "finding$index"
            out["${prefix}Code"] = finding.code
            when (finding.code) {
                "MEDIA_SIZE_UNSUPPORTED" -> {
                    out["${prefix}mediaSize"] = settings.mediaSize?.trim().orEmpty()
                    val sizes = caps.mediaSizes.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                    if (sizes.isNotEmpty()) out["${prefix}supportedMediaSizes"] = sizes.joinToString(LIST_SEPARATOR)
                }
                "TRAY_UNKNOWN" -> {
                    out["${prefix}tray"] = settings.trayName?.trim().orEmpty()
                    val trays = caps.trays.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                    if (trays.isNotEmpty()) out["${prefix}supportedTrays"] = trays.joinToString(LIST_SEPARATOR)
                }
                "COPIES_ABOVE_LIMIT" -> {
                    caps.maxCopies?.let { out["${prefix}max"] = it.toString() }
                    out["${prefix}requested"] = settings.copies.toString()
                }
                "COLOUR_CONTENT_TO_MONO" -> {
                    facts.colourPages?.let { out["${prefix}colourPages"] = it.toString() }
                }
                "FILE_SIZE_DIFFERS_FROM_PAPER" -> {
                    val known = facts.pageSizes
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) }
                        .distinct()
                    if (known.isNotEmpty()) out["${prefix}filePageSizes"] = known.joinToString(LIST_SEPARATOR)
                    out["${prefix}paperSize"] = settings.mediaSize?.trim().orEmpty()
                }
                // The three capability refusals carry nothing: the code is the whole finding.
                else -> Unit
            }
        }
        return out
    }

    /**
     * The refusal as the bridge carries it, or null when nothing blocking was found.
     *
     * This is the whole of what a caller needs: [PrintSubmitGuard] owns the decision, this owns the shape.
     */
    fun refusal(
        settings: PrintSettings,
        caps: PrinterCaps,
        facts: DocumentFacts
    ): Map<String, Any?>? {
        val findings = PrintCompatibility.check(settings, caps, facts)
        if (findings.none { it.blocking }) return null
        return linkedMapOf(
            "reason" to REASON,
            "params" to params(findings, settings, caps, facts)
        )
    }

    /** The codes a params map names, in order. Used by the message layer and by the tests that hold the table. */
    fun codesIn(params: Map<String, String>): List<String> {
        val count = params["findingCount"]?.toIntOrNull() ?: return emptyList()
        return (0 until count).mapNotNull { params["finding${it}Code"] }
    }

    /** The values [index]'s finding carries, with the index prefix stripped. */
    fun valuesIn(params: Map<String, String>, index: Int): Map<String, String> {
        val prefix = "finding$index"
        return params
            .filterKeys { it.startsWith(prefix) && it != "${prefix}Code" }
            .mapKeys { it.key.removePrefix(prefix) }
    }
}
