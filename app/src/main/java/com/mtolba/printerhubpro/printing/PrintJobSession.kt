package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions
import com.mtolba.printerhubpro.document.JobOptionPlan
import com.mtolba.printerhubpro.document.ResolvedOptions

/**
 * Spec 8.48-8.52: one job made of several documents, in the order the user arranged them.
 *
 * The single-source preview session is untouched: the preview, page selection and submit still read it.
 * This holds only what a job needs, the documents, the job-wide options and the per-document overrides,
 * and answers with the ordered state the bridge hands to the UI. Pure Kotlin: nothing here touches
 * Android, and the totals come from [DocumentJobPlanner] so the job sheet and the documents agree.
 */
class PrintJobSession(
    jobWide: ResolvedOptions = DEFAULT_JOB_OPTIONS
) {
    /**
     * One document as the bridge saw it. [pageCount] is 0 when the count is unknown, and the facts then
     * carry null rather than 0, so the planner says "unknown" instead of "no pages".
     */
    data class Document(
        val uri: String,
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val pageCount: Int,
        /** True when the document prints as text only, so its layout is lost (spec 8.46). */
        val textOnly: Boolean,
        val facts: DocumentFacts = DocumentFacts(totalPages = pageCount.takeIf { it > 0 })
    )

    /** What happened to one document when the job was sent. */
    enum class Outcome { PENDING, PRINTED, HELD, UNCERTAIN, FAILED, NOT_ATTEMPTED }

    private val documents = mutableListOf<Document>()
    private val outcomes = mutableMapOf<Int, Pair<Outcome, String>>()
    private var jobWideOptions = jobWide
    private val overrides = linkedMapOf<Int, DocOptions>()

    fun size(): Int = documents.size

    /** Records what happened to one document. The submit run is the only caller. */
    fun record(index: Int, outcome: Outcome, message: String = "") {
        if (index in documents.indices) outcomes[index] = outcome to message
    }

    fun outcomeOf(index: Int): Outcome = outcomes[index]?.first ?: Outcome.PENDING

    fun resetOutcomes() = outcomes.clear()

    /** Pages this run really printed: a document whose count is unknown adds nothing it cannot prove. */
    fun printedPages(): Int =
        documents.indices.sumOf { index ->
            if (outcomeOf(index) == Outcome.PRINTED) documents[index].pageCount else 0
        }

    fun printedDocuments(): Int = documents.indices.count { outcomeOf(it) == Outcome.PRINTED }

    fun documents(): List<Document> = documents.toList()

    fun add(document: Document): Int {
        documents += document
        return documents.size - 1
    }

    /** Spec 8.48: removes one document; the overrides above it move down with their documents. */
    fun remove(index: Int): Boolean {
        if (index !in documents.indices) return false
        documents.removeAt(index)
        reindex { if (it > index) it - 1 else it }
        return true
    }

    /** Spec 8.49: the order is the user's, and an override travels with its document. */
    fun move(from: Int, to: Int): Boolean {
        if (from !in documents.indices || to !in documents.indices || from == to) return false
        val document = documents.removeAt(from)
        documents.add(to, document)
        val reordered = linkedMapOf<Int, DocOptions>()
        overrides.forEach { (index, options) ->
            val moved = when {
                index == from -> to
                from < to && index in (from + 1)..to -> index - 1
                to < from && index in to until from -> index + 1
                else -> index
            }
            reordered[moved] = options
        }
        overrides.clear()
        overrides.putAll(reordered)
        return true
    }

    fun setJobOptions(options: ResolvedOptions) {
        jobWideOptions = options
    }

    /** Spec 8.52: the options every document without an override takes, as the bridge last set them. */
    fun jobOptions(): ResolvedOptions = jobWideOptions

    /** Spec 8.52: the overrides this document carries, or null when it takes the job's values. */
    fun overridesOf(index: Int): DocOptions? = overrides[index]

    /**
     * A different first document is a different job: nothing picked for the previous one belongs to it.
     * The job-wide options are kept, because they are the print settings the user chose, not a document.
     */
    fun clear() {
        documents.clear()
        overrides.clear()
        outcomes.clear()
    }

    /** Spec 8.52: this document's own options. A missing field means "the job's value". */
    fun setDocumentOptions(index: Int, options: DocOptions): Boolean {
        if (index !in documents.indices) return false
        overrides[index] = options
        return true
    }

    fun clearDocumentOptions(index: Int): Boolean = overrides.remove(index) != null

    /** Spec 8.52: the options that really apply to one document. */
    fun effectiveOptions(index: Int): ResolvedOptions = optionPlan().effective(index)

    /** Spec 8.51: totals over the documents in order, with the planner's warnings. */
    fun estimate(): JobEstimate =
        DocumentJobPlanner.plan(documents.map { JobDocument(it.facts, it.displayName, it.textOnly) })

    /** The state the bridge hands to the UI. Keys are stable; a UI may ignore any of them. */
    fun state(): Map<String, Any?> {
        val plan = optionPlan()
        val estimate = estimate()
        return mapOf(
            "documentCount" to documents.size,
            "documents" to documents.mapIndexed { index, document ->
                val options = plan.effective(index)
                mapOf(
                    "index" to index,
                    "fileName" to document.displayName,
                    "mimeType" to document.mimeType,
                    "sizeBytes" to document.sizeBytes,
                    "pages" to document.pageCount,
                    "pagesKnown" to (document.facts.totalPages != null),
                    "textOnly" to document.textOnly,
                    "outcome" to outcomeOf(index).name,
                    "message" to (outcomes[index]?.second ?: ""),
                    "options" to mapOf(
                        "copies" to options.copies,
                        "duplex" to options.duplex,
                        "colorMode" to options.colorMode,
                        "paperSize" to options.paperSize,
                        "pagesPerSheet" to options.pagesPerSheet,
                        // Spec 8.52: the range this document prints, and the key the UI reads to know
                        // that this host really carries one before it offers the control that sets it.
                        "pageRange" to options.pageRange,
                        // 34.26: the job's margin, and whether anyone chose one. A cleared margin and
                        // an untouched job are different states, and the UI needs the difference to
                        // decide whether to show a number at all.
                        "marginMm" to options.marginMm,
                        "marginSpecified" to options.marginSpecified
                    )
                )
            },
            // Spec 8.51: what was planned against what was really printed, so the sheet cannot claim
            // ten pages when four went out. totalsMatch is null while the planned count is unknown.
            "printedPages" to printedPages(),
            "printedDocuments" to printedDocuments(),
            "plannedTotalPages" to estimate.totalImpressions,
            "totalsMatch" to when {
                estimate.totalImpressions == null -> null
                else -> printedDocuments() == documents.size &&
                    printedPages() == estimate.totalImpressions
            },
            "totalPages" to estimate.totalImpressions,
            "totalSheets" to estimate.totalSheets,
            "estimated" to estimate.estimated,
            "warnings" to estimate.warnings.map { mapOf("code" to it.code, "text" to it.textAr) },
            "problems" to plan.validate(documents.size)
        )
    }

    private fun optionPlan(): JobOptionPlan = JobOptionPlan(jobWideOptions, overrides.toMap())

    /** Rewrites every override key through [shift], dropping any that would fall outside the job. */
    private fun reindex(shift: (Int) -> Int) {
        val moved = linkedMapOf<Int, DocOptions>()
        overrides.toSortedMap().forEach { (index, options) ->
            val next = shift(index)
            if (next in documents.indices) moved[next] = options
        }
        overrides.clear()
        overrides.putAll(moved)
    }

    companion object {
        val DEFAULT_JOB_OPTIONS = ResolvedOptions(
            copies = 1,
            duplex = false,
            colorMode = null,
            paperSize = null,
            pagesPerSheet = 1,
            // A job with no range prints whole documents, which is what it printed before 8.52.
            pageRange = null
        )
    }
}
