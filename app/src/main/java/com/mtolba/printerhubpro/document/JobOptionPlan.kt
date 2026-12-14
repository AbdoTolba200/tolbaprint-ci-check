package com.mtolba.printerhubpro.document

/** What one document may override. Null means "use the job's value". */
data class DocOptions(
    val copies: Int? = null,
    val duplex: Boolean? = null,
    val colorMode: String? = null,
    val paperSize: String? = null,
    val pagesPerSheet: Int? = null,
    /** Spec 8.52: this document's own pages ("All", "1-3", "2,5"); null means the whole document. */
    val pageRange: String? = null
)

data class ResolvedOptions(
    val copies: Int,
    val duplex: Boolean,
    val colorMode: String?,
    val paperSize: String?,
    val pagesPerSheet: Int,
    /** Spec 8.52: the pages that really print; null is the whole document. */
    val pageRange: String? = null,
    /**
     * Spec 34.26: the job-wide margin in whole millimetres. The margin is one number for the whole job,
     * matching MarginChoice - not a per-document option.
     *
     * [marginSpecified] carries the third state the bridge sends: false means nobody has said anything
     * about the margin (keep whatever the job had), true with a null [marginMm] means the user cleared
     * it. Without the flag those two are the same value, and a cleared margin would silently come back.
     */
    val marginHundredthsOfMm: Int? = null,
    val marginSpecified: Boolean = false
)

/** Spec 8.52: options for each document or for the whole job. The job value applies unless a document overrides it. */
class JobOptionPlan(private val jobWide: ResolvedOptions, overrides: Map<Int, DocOptions> = emptyMap()) {
    private val perDocument = overrides.toMutableMap()

    fun override(documentIndex: Int, options: DocOptions) { perDocument[documentIndex] = options }

    fun clearOverride(documentIndex: Int) { perDocument.remove(documentIndex) }

    fun effective(documentIndex: Int): ResolvedOptions {
        val o = perDocument[documentIndex] ?: return jobWide
        return ResolvedOptions(
            copies = o.copies ?: jobWide.copies,
            duplex = o.duplex ?: jobWide.duplex,
            colorMode = o.colorMode ?: jobWide.colorMode,
            paperSize = o.paperSize ?: jobWide.paperSize,
            pagesPerSheet = o.pagesPerSheet ?: jobWide.pagesPerSheet,
            pageRange = o.pageRange ?: jobWide.pageRange,
            // The margin is job-wide: DocOptions has no margin field, so this pass-through is the only
            // thing that keeps a document with any override from silently losing the job's margin.
            marginHundredthsOfMm = jobWide.marginHundredthsOfMm,
            marginSpecified = jobWide.marginSpecified
        )
    }

    /** Problems found; empty when every document resolves to valid options. */
    fun validate(documentCount: Int): List<String> {
        val problems = mutableListOf<String>()
        perDocument.keys.filter { it < 0 || it >= documentCount }.sorted().forEach { problems += "OVERRIDE_FOR_MISSING_DOCUMENT_$it" }
        for (i in 0 until documentCount) {
            val e = effective(i)
            if (e.copies < 1) problems += "COPIES_INVALID_$i"
            if (e.pagesPerSheet < 1) problems += "PAGES_PER_SHEET_INVALID_$i"
        }
        return problems
    }
}
