package com.mtolba.printerhubpro.printing

/**
 * Spec §32: what can actually be known about the document before printing, and what cannot.
 *
 * Pure Kotlin, no PDF library: the caller supplies the facts it could read, this turns them into the
 * numbers a person cares about (sheets, impressions) and names every assumption it had to make.
 * Nothing here claims a measurement it did not get.
 */
data class DocumentFacts(
    /** Pages in the file, when the reader could count them. */
    val totalPages: Int? = null,
    /** Pages the user selected; null means "everything". */
    val selectedPages: List<Int>? = null,
    val copies: Int = 1,
    val duplex: Boolean = false,
    /** Distinct page sizes the reader saw, e.g. ["A4", "A5"]. Empty when it could not tell. */
    val pageSizes: List<String> = emptyList(),
    /** Pages that are image-only (scanned) when the reader could tell. */
    val scannedPages: Int? = null,
    /** Pages that carry any non-greyscale content, when the reader could tell. */
    val colourPages: Int? = null
)

data class DocumentEstimate(
    /** Pages that will be printed, after the selection and copies. */
    val impressions: Int?,
    /** Physical sheets, when duplex is on. */
    val sheets: Int?,
    /** True when the sheet count depends on an assumption this code states. */
    val estimated: Boolean,
    val warnings: List<Reason>
)

object DocumentPlanEstimator {

    fun estimate(facts: DocumentFacts): DocumentEstimate {
        val warnings = mutableListOf<Reason>()
        val copies = facts.copies.coerceAtLeast(1)
        val pagesInFile = facts.totalPages?.takeIf { it > 0 }

        val pagesPrinted = when {
            facts.selectedPages != null -> facts.selectedPages.distinct().count { page ->
                page >= 1 && (pagesInFile == null || page <= pagesInFile)
            }
            pagesInFile != null -> pagesInFile
            else -> null
        }

        if (pagesInFile == null) {
            warnings += Reason("PAGES_UNKNOWN", "عدد صفحات المستند غير معروف؛ لا أستطيع حساب عدد الأوراق.", null)
        }
        if (facts.selectedPages != null && pagesInFile != null) {
            val outside = facts.selectedPages.filter { it < 1 || it > pagesInFile }
            if (outside.isNotEmpty()) {
                warnings += Reason(
                    "SELECTION_OUTSIDE_DOCUMENT",
                    "صفحات محددة خارج المستند وتم تجاهلها: ${outside.joinToString(",")}.",
                    null
                )
            }
        }

        // 7d P1: duplex pairs pages within ONE copy, so each copy starts a fresh sheet.
        // ceil(pages*copies/2) is the wrong arithmetic: 3 pages x 2 copies is 4 sheets, not 3.
        val impressions = pagesPrinted?.let { it * copies }
        val sheetsPerCopy = pagesPrinted?.let { if (facts.duplex) (it + 1) / 2 else it }
        val sheets = sheetsPerCopy?.let { it * copies }
        // The single-sided last face depends on the page count per copy, not on impressions:
        // 3 pages x 2 copies has a single-sided last face in every copy, but 3 impressions is odd
        // while 4 impressions (2 pages x 2 copies) is not, which the old check got backwards.
        if (facts.duplex && pagesPrinted != null && pagesPrinted % 2 == 1) {
            warnings += Reason(
                "LAST_SHEET_SINGLE_SIDED",
                "عدد الصفحات فردي: الوجه الأخير من آخر ورقة سيُطبع على وجه واحد.",
                null
            )
        }
        if (facts.duplex) {
            warnings += Reason(
                "DUPLEX_ASSUMPTION",
                "حساب الأوراق على الوجهين يفترض طباعة صفحتين متتاليتين على الورقة نفسها.",
                null
            )
        }

        // 7e P1: an unclassified page is not a size. It is reported as unknown, and it must not turn
        // a uniform document into a "mixed sizes" warning by being counted as a size of its own.
        val unknownSizePages = facts.pageSizes.count { it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) }
        val knownSizes = facts.pageSizes
            .filterNot { it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) }
            .distinct()
        if (knownSizes.size > 1) {
            warnings += Reason(
                "MIXED_PAGE_SIZES",
                "المستند يحتوي مقاسات صفحات مختلفة: ${knownSizes.joinToString("، ")}. " +
                    "الدرج المختار يجب أن يطابق المقاس المطلوب، وقد لا يناسب الباقي.",
                null
            )
        }
        if (unknownSizePages > 0) {
            warnings += Reason(
                "PAGE_SIZE_UNKNOWN",
                "$unknownSizePages صفحة بمقاس غير معروف؛ قد لا يناسبها الدرج المختار.",
                null
            )
        }

        val scanned = facts.scannedPages ?: 0
        if (scanned > 0) {
            warnings += Reason(
                "SCANNED_PAGES",
                "$scanned صفحة تبدو صورًا ممسوحة (بدون نص قابل للاختيار). قد لا يمكن البحث فيها، " +
                    "وتشكيل النص العربي فيها يتبع الصورة لا التطبيق.",
                null
            )
        }

        val colour = facts.colourPages ?: 0
        if (colour > 0) {
            warnings += Reason(
                "COLOUR_CONTENT",
                "$colour صفحة تحتوي ألوانًا؛ الطباعة بالأبيض والأسود ستغيّر مظهرها.",
                null
            )
        }

        return DocumentEstimate(
            impressions = impressions,
            sheets = sheets,
            estimated = facts.duplex || facts.totalPages == null,
            warnings = warnings
        )
    }
}
