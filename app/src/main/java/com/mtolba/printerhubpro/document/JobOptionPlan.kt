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
    val pageRange: String? = null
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
            pageRange = o.pageRange ?: jobWide.pageRange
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
