package com.mtolba.printerhubpro.printing

/** What a user can really choose after an interrupted send. */
enum class ResumeCapability {
    /** PDF: a new job for pages N..end is possible (IPP page-ranges, or the existing filtered-PDF path). */
    FROM_PAGE_POSSIBLE,
    /** Text, images, DOCX text, RAW streams: no reliable page boundary. Only "send everything again". */
    RESEND_ALL_ONLY
}

object ResumePlanner {
    fun capability(isPdf: Boolean): ResumeCapability =
        if (isPdf) ResumeCapability.FROM_PAGE_POSSIBLE else ResumeCapability.RESEND_ALL_ONLY
}

sealed class ResumePlan {
    /** Page-range string for the NEW job, e.g. "4-10" or "6,8-9". */
    data class PageRange(val range: String) : ResumePlan()
    /** Everything the job wanted lies before the chosen page. */
    object NothingLeft : ResumePlan()
    data class Unsupported(val reason: String) : ResumePlan()
}

/**
 * Computes the page range for "continue from page N". The app cannot know how many pages
 * actually printed (an uncertain outcome means no reliable count), so N comes from the user.
 * The original selection is respected: "2-4,8-12" continued from 9 becomes "9-12".
 */
fun planContinueFrom(originalRange: String, totalPages: Int?, startPage: Int): ResumePlan {
    if (startPage < 1) return ResumePlan.Unsupported("Start page must be 1 or more.")
    val token = originalRange.trim()
    val whole = token.isEmpty() || token.equals("all", true) || token == "الكل" || token == "*"
    val segments = mutableListOf<Pair<Int, Int>>()
    if (whole) {
        if (totalPages == null || totalPages < 1) {
            return ResumePlan.Unsupported("The page count of this document is unknown, so a start page cannot be applied.")
        }
        segments += 1 to totalPages
    } else {
        for (part in token.split(',')) {
            val p = part.trim()
            val m = Regex("^(\\d+)(?:\\s*-\\s*(\\d+))?$").matchEntire(p)
                ?: return ResumePlan.Unsupported("Page range '$token' is not understood.")
            // toIntOrNull: a digit run longer than Int.MAX_VALUE must be rejected, not crash.
            val a = m.groupValues[1].toIntOrNull()
                ?: return ResumePlan.Unsupported("Page range '$token' is not understood.")
            val b = m.groupValues[2].ifEmpty { m.groupValues[1] }.toIntOrNull()
                ?: return ResumePlan.Unsupported("Page range '$token' is not understood.")
            if (a < 1 || b < a) return ResumePlan.Unsupported("Page range '$token' is not understood.")
            segments += a to b
        }
    }
    val kept = segments.mapNotNull { (a, b) ->
        val end = if (totalPages != null) minOf(b, totalPages) else b
        val start = maxOf(a, startPage)
        if (start > end) null else start to end
    }
    if (kept.isEmpty()) return ResumePlan.NothingLeft
    return ResumePlan.PageRange(kept.joinToString(",") { (a, b) -> if (a == b) "$a" else "$a-$b" })
}
