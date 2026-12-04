package com.mtolba.printerhubpro.printing

/**
 * Row 7.2: what a colour sample supports. [of] answers "was colour seen":
 *  - true: at least one sampled page carried colour. That is a fact even when only some pages were sampled.
 *  - false: every page of the document was sampled, every sampled page rendered, and none had colour.
 *  - null: it cannot be told (pages not sampled, or a page failed to render and nothing coloured was found).
 * [ColourSampleAggregator.colourPages] keeps counting colour pages and still returns null for a partial
 * sample; this is a separate question and does not change that count.
 */
object ColourSeenVerdict {
    fun of(perPage: List<Boolean?>, sampledPages: Int, totalPages: Int): Boolean? {
        if (perPage.any { it == true }) return true
        if (sampledPages < totalPages) return null
        if (perPage.any { it == null }) return null
        return false
    }
}
