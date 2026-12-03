package com.mtolba.printerhubpro.document

import com.mtolba.printerhubpro.printing.DocumentEstimate
import com.mtolba.printerhubpro.printing.DocumentFacts
import com.mtolba.printerhubpro.printing.DocumentPlanEstimator

sealed class PageSelection {
    data class Pages(val pages: List<Int>) : PageSelection()
    data class Invalid(val code: String) : PageSelection()

    companion object {
        /** "", "all" or "الكل" select every page; otherwise comma lists of n and a-b. Out-of-range input is invalid, not clipped. */
        fun parse(text: String, total: Int): PageSelection {
            if (total <= 0) return Invalid("PAGE_COUNT_UNKNOWN")
            val t = text.trim()
            if (t.isEmpty() || t.equals("all", true) || t == "الكل") return Pages((1..total).toList())
            val out = sortedSetOf<Int>()
            for (raw in t.split(',', '،')) {
                val part = raw.trim()
                if (part.isEmpty()) return Invalid("FORMAT")
                val bounds = part.split('-')
                val a = bounds[0].trim().toIntOrNull() ?: return Invalid("FORMAT")
                val b = when (bounds.size) {
                    1 -> a
                    2 -> bounds[1].trim().toIntOrNull() ?: return Invalid("FORMAT")
                    else -> return Invalid("FORMAT")
                }
                if (a < 1 || b < a || b > total) return Invalid("OUT_OF_RANGE")
                for (p in a..b) out += p
            }
            return Pages(out.toList())
        }
    }
}

data class PrintPreviewSummary(
    /** The pages that enter the print plan. These are exactly the pages the user selected. */
    val planPages: List<Int>,
    val selectedCount: Int,
    val totalCopies: Int,
    val estimate: DocumentEstimate?,
    val canSend: Boolean,
    val blockReason: String?
)

/** Spec 9.1: selected pages, copies and sheets from one place, and no send without valid pages. */
object PrintSelectionGate {
    fun summarize(selection: PageSelection, totalPages: Int, copies: Int, duplex: Boolean): PrintPreviewSummary =
        when (selection) {
            is PageSelection.Invalid -> PrintPreviewSummary(emptyList(), 0, copies, null, false, selection.code)
            is PageSelection.Pages -> {
                if (selection.pages.isEmpty()) {
                    PrintPreviewSummary(emptyList(), 0, copies, null, false, "NO_PAGES")
                } else {
                    val est = DocumentPlanEstimator.estimate(
                        DocumentFacts(totalPages = totalPages, selectedPages = selection.pages, copies = copies, duplex = duplex)
                    )
                    PrintPreviewSummary(selection.pages, selection.pages.size, copies.coerceAtLeast(1), est, true, null)
                }
            }
        }
}
