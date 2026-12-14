package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions
import com.mtolba.printerhubpro.document.ResolvedOptions

/**
 * Spec 8.48-8.52: the arguments the job bridge methods read, in one place.
 *
 * The bridge hands Flutter's raw argument map to the activity; this turns it into the values the job
 * uses, and answers null or "the job's value" rather than guessing when something is missing. Pure
 * Kotlin, so the argument contract can be tested without a Flutter engine.
 */
object PrintJobArgs {

    const val INDEX = "index"
    const val FROM_INDEX = "fromIndex"
    const val TO_INDEX = "toIndex"
    const val COPIES = "copies"
    const val DUPLEX = "duplex"
    /** The submit path's duplex is the printer's own mode name, not a Boolean; see [withDocumentOptions]. */
    const val DUPLEX_MODE = "duplexMode"
    const val COLOR_MODE = "colorMode"
    const val PAPER_SIZE = "paperSize"
    const val PAGES_PER_SHEET = "pagesPerSheet"
    /** Spec 8.52: one document's own pages. Absent means the whole document. */
    const val PAGE_RANGE = "pageRange"
    /**
     * Spec 34.26: the job-wide margin in MILLIMETRES, the unit the control speaks. The name says the unit
     * because the app's own field is hundredths of a millimetre (marginHundredthsOfMm), and one name for
     * two units is how a number ends up a hundred times too small. Tri-state: absent keeps, present-null
     * clears, a number sets.
     */
    const val MARGIN_MILLIMETRES = "marginMillimetres"

    /** A document index, or null when the caller sent none or sent something that is not a number. */
    fun index(args: Map<String, *>, key: String = INDEX): Int? = when (val value = args[key]) {
        is Int -> value
        is Number -> value.toInt()
        else -> null
    }

    /** Spec 8.52: this document's overrides. A missing field stays null, so the job's value applies. */
    fun documentOptions(args: Map<String, *>): DocOptions = DocOptions(
        copies = index(args, COPIES),
        duplex = args[DUPLEX] as? Boolean,
        colorMode = (args[COLOR_MODE] as? String)?.takeIf { it.isNotBlank() },
        paperSize = (args[PAPER_SIZE] as? String)?.takeIf { it.isNotBlank() },
        pagesPerSheet = index(args, PAGES_PER_SHEET),
        pageRange = (args[PAGE_RANGE] as? String)?.takeIf { it.isNotBlank() }
    )

    /**
     * Spec 8.52: the job-wide options from a bridge call. A field the caller left out keeps the value the
     * job already has, so a call that changes the copy count does not silently reset colour or paper.
     */
    fun jobOptions(args: Map<String, *>, current: ResolvedOptions): ResolvedOptions {
        val margin = marginOf(args, current)
        return ResolvedOptions(
            copies = index(args, COPIES)?.takeIf { it > 0 } ?: current.copies,
            duplex = args[DUPLEX] as? Boolean ?: current.duplex,
            colorMode = (args[COLOR_MODE] as? String)?.takeIf { it.isNotBlank() } ?: current.colorMode,
            paperSize = (args[PAPER_SIZE] as? String)?.takeIf { it.isNotBlank() } ?: current.paperSize,
            pagesPerSheet = index(args, PAGES_PER_SHEET)?.takeIf { it > 0 } ?: current.pagesPerSheet,
            pageRange = (args[PAGE_RANGE] as? String)?.takeIf { it.isNotBlank() } ?: current.pageRange,
            marginHundredthsOfMm = margin.marginHundredthsOfMm,
            marginSpecified = margin.marginSpecified
        )
    }

    /**
     * Spec 34.26: the job's margin after this call, as a tri-state.
     *
     * [Map.containsKey] is the discriminator, not a nullable read: Flutter's standard codec keeps a key
     * whose value is null, and that is exactly how the UI says "the user cleared the margin". An absent
     * key keeps the job's current value; a present null clears it; a present number sets it, and 0 is a
     * real request for edge-to-edge rather than a missing value.
     */
    fun marginOf(args: Map<String, *>, current: ResolvedOptions): ResolvedOptions {
        if (!args.containsKey(MARGIN_MILLIMETRES)) return current
        // 34.26: the control speaks millimetres and the job keeps hundredths, so the conversion happens
        // here - the boundary - exactly once, and nothing downstream reads a millimetre number as if it
        // were hundredths or the other way round.
        val value = (args[MARGIN_MILLIMETRES] as? Number)?.toInt()?.coerceAtLeast(0)
        return current.copy(
            marginHundredthsOfMm = value?.let { MarginValues.hundredthsOf(it.toDouble()) },
            marginSpecified = true
        )
    }

    /**
     * Spec 8.52: one document's submit arguments, with its own overrides laid over the job's.
     *
     * Only the fields the document really overrides are replaced, so a document that overrides copies keeps
     * the job's colour, paper and duplex, and every other document keeps the job's arguments untouched.
     * Duplex is a Boolean on a document and a printer mode name on the submit: "on" keeps the job's own
     * duplex mode when that mode is a duplex one, and otherwise names long-edge duplex, which is the mode
     * every duplex printer this app talks to offers.
     */
    fun withDocumentOptions(args: Map<String, *>, options: DocOptions?): Map<String, Any?> {
        val merged = LinkedHashMap<String, Any?>(args.size + 4)
        args.forEach { (key, value) -> merged[key] = value }
        if (options == null) return merged
        options.copies?.takeIf { it > 0 }?.let { merged[COPIES] = it }
        options.colorMode?.takeIf { it.isNotBlank() }?.let { merged[COLOR_MODE] = it }
        options.paperSize?.takeIf { it.isNotBlank() }?.let { merged[PAPER_SIZE] = it }
        options.duplex?.let { on ->
            val jobMode = (args[DUPLEX_MODE] as? String).orEmpty()
            merged[DUPLEX_MODE] = when {
                !on -> "SIMPLEX"
                jobMode.startsWith("DUPLEX") -> jobMode
                else -> "DUPLEX_LONG"
            }
        }
        // 8.52/6.19: a document's own pages per side. It was resolved into the options the state shows and
        // counted in the estimate, then dropped here, so a document could promise four pages to a sheet and
        // the printer was still handed one. Zero and below are not an override: the job's value stands.
        options.pagesPerSheet?.takeIf { it > 0 }?.let { merged[PAGES_PER_SHEET] = it }
        options.pageRange?.takeIf { it.isNotBlank() }?.let { merged[PAGE_RANGE] = it }
        return merged
    }

    /**
     * Spec 8.52: the range one document is submitted with. A document that carries no range of its own
     * prints whole, which is the one string the submit path has always been given for a job.
     */
    fun rangeOf(options: ResolvedOptions): String =
        options.pageRange?.takeIf { it.isNotBlank() } ?: "All"
}
