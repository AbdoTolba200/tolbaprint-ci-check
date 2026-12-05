package com.mtolba.printerhubpro.faults.text

/**
 * The model family a printer belongs to, as the vendor error-code database names it.
 *
 * The database families are slugs of the model the vendor sells: `brother-mfc-l2710dw`,
 * `canon-ir-2425`, `zebra-zd420`. A printer belongs to one of them only when its own reported brand and
 * model, reduced to that same form, name one of them exactly. Nothing here guesses:
 *
 * - the brand is optional, because some devices report only a model, but the model is required;
 * - a near miss is not a match. `canon-ir2425` is not `canon-ir-2425`, so that printer gets no family
 *   and the vendor database does not answer for it. The brain answers, exactly as it does today;
 * - the brand and model must be what the device reported. A catalog name is a guess about the device,
 *   not evidence from it, and is never passed in here.
 */
object FaultFamily {

    /** The database family this printer belongs to, or null when its reported name is not one of them. */
    fun of(brand: String?, model: String?, knownFamilies: Set<String>): String? {
        val modelSlug = slug(model) ?: return null
        val brandSlug = slug(brand)
        if (brandSlug != null) {
            val both = "$brandSlug-$modelSlug"
            if (both in knownFamilies) return both
        }
        return if (modelSlug in knownFamilies) modelSlug else null
    }

    /** Lower case, runs of anything that is not a letter or digit become one dash, no leading or trailing dash. */
    fun slug(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val sb = StringBuilder(text.length)
        var lastDash = false
        for (ch in text.lowercase()) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch)
                lastDash = false
            } else if (!lastDash) {
                sb.append('-')
                lastDash = true
            }
        }
        val slug = sb.toString().trim('-')
        return if (slug.isEmpty()) null else slug
    }
}
