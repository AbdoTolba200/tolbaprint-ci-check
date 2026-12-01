package com.mtolba.printerhubpro.printing

/**
 * Interrupted send (spec 34): after an uncertain outcome the user may choose exactly which pages to
 * send again, as a page list ("3-7, 9"), not only "continue from page N".
 *
 * PDF only. Text, images, DOCX-text and RAW streams have no page boundary the engine can trust, so
 * the honest answer there stays "the whole document again" (see [ResumePlanner.capability]).
 *
 * The engine still cannot know how many pages actually printed: this plans what the user asked for,
 * and [ResumeSelectionPlan.outsideOriginalSelection] points out pages the original job never asked
 * for, so the UI can warn instead of silently printing something new.
 */
data class ResumeSelectionPlan(
    /** Normalized range for the NEW job, e.g. "3-7,9". Null when the selection is invalid. */
    val range: String?,
    /** Ascending, distinct pages. */
    val pages: List<Int>,
    /** Selected pages that were not part of the original job's selection. */
    val outsideOriginalSelection: List<Int>,
    val totalPagesKnown: Boolean,
    /** User-facing Arabic reason when the selection cannot be used. */
    val error: String?
) {
    val ok: Boolean get() = error == null && range != null
}

private const val MAX_EXPANDED_PAGES = 5000

fun planResumeSelection(originalRange: String, totalPages: Int?, selection: String): ResumeSelectionPlan {
    val knownTotal = totalPages != null && totalPages > 0
    if (selection.isBlank()) {
        return ResumeSelectionPlan(
            null, emptyList(), emptyList(), knownTotal,
            "أدخل أرقام الصفحات المطلوبة، مثل 3-7 أو 3-7,9."
        )
    }
    val parsed = parsePageTokens(selection)
        ?: return ResumeSelectionPlan(
            null, emptyList(), emptyList(), knownTotal,
            "صيغة الصفحات غير مفهومة: \"$selection\". استخدم أرقامًا أو نطاقات مثل 3-7,9."
        )
    if (parsed.isEmpty()) {
        return ResumeSelectionPlan(null, emptyList(), emptyList(), knownTotal, "لم يتم اختيار أي صفحة.")
    }
    val pages = parsed.distinct().sorted()
    if (pages.first() < 1) {
        return ResumeSelectionPlan(null, emptyList(), emptyList(), knownTotal, "أرقام الصفحات تبدأ من 1.")
    }
    val total = totalPages
    if (total != null && total > 0 && pages.last() > total) {
        return ResumeSelectionPlan(
            null, emptyList(), emptyList(), true,
            "المستند يحتوي $total صفحة فقط."
        )
    }
    val original = originalPageSet(originalRange, totalPages)
    val outside = if (original == null) emptyList() else pages.filter { it !in original }
    return ResumeSelectionPlan(
        range = formatPageRanges(pages),
        pages = pages,
        outsideOriginalSelection = outside,
        totalPagesKnown = knownTotal,
        error = null
    )
}

/** "3-7, 9" -> [3,4,5,6,7,9]. Null when the text is not a page list at all. */
internal fun parsePageTokens(raw: String): List<Int>? {
    val normalized = normalizeDigits(raw)
        .replace('،', ',')
        .replace('–', '-')
        .replace('—', '-')
    val out = mutableListOf<Int>()
    for (part in normalized.split(',')) {
        val token = part.trim()
        if (token.isEmpty()) continue
        val match = Regex("^(\\d+)(?:-(\\d+))?$").matchEntire(token) ?: return null
        val start = match.groupValues[1].toIntOrNull() ?: return null
        val end = match.groupValues[2].ifEmpty { match.groupValues[1] }.toIntOrNull() ?: return null
        if (start < 1 || end < start) return null
        if (end - start > MAX_EXPANDED_PAGES) return null
        for (page in start..end) out += page
    }
    return out
}

/** [3,4,5,7,9,10] -> "3-5,7,9-10". */
internal fun formatPageRanges(pages: List<Int>): String {
    if (pages.isEmpty()) return ""
    val sorted = pages.distinct().sorted()
    val parts = mutableListOf<String>()
    var start = sorted.first()
    var previous = start
    for (page in sorted.drop(1)) {
        if (page == previous + 1) {
            previous = page
            continue
        }
        parts += if (start == previous) "$start" else "$start-$previous"
        start = page
        previous = page
    }
    parts += if (start == previous) "$start" else "$start-$previous"
    return parts.joinToString(",")
}

/** Pages the original job asked for, or null when that cannot be known. */
private fun originalPageSet(originalRange: String, totalPages: Int?): Set<Int>? {
    val token = originalRange.trim()
    val whole = token.isEmpty() || token.equals("all", true) || token == "الكل" || token == "*"
    if (whole) {
        val total = totalPages ?: return null
        if (total < 1) return null
        return (1..total).toSet()
    }
    val parsed = parsePageTokens(token) ?: return null
    return parsed.toSet()
}

/** Arabic-Indic and Persian digits to ASCII, so "٣-٥" works like "3-5". */
internal fun normalizeDigits(raw: String): String = buildString {
    for (ch in raw) {
        append(
            when (ch) {
                in '\u0660'..'\u0669' -> '0' + (ch - '\u0660')
                in '\u06F0'..'\u06F9' -> '0' + (ch - '\u06F0')
                else -> ch
            }
        )
    }
}
