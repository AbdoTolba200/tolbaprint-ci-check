package com.mtolba.printerhubpro.ui.screens

/**
 * The two range fields: what the person typed, or the reason it cannot be swept.
 *
 * The screen used to answer this by itself: `(end.value.toIntOrNull() ?: 254).coerceAtMost(254)`.
 * A typed 300 became a sweep to 254 and a typed "abc" became a sweep to 254, both silently, while
 * the field went on showing what the person wrote. The start field was not checked at all, and the
 * two were never compared, so a typed start of 200 with an end of 100 swept 100..200.
 *
 * The engine already owns this rule and names its refusals: `src/lib.rs` refuses a start or end
 * outside `1..=254` with `HOST_OUT_OF_RANGE` on both the run path and the plan path, and
 * `discovery/scan_policy.rs` refuses an inverted range with `RANGE_INVERTED`. This is that rule as
 * a pre-flight mirror, so the person reads the refusal before a sweep starts instead of after it
 * comes back refused. The mirror speaks the engine's names rather than inventing its own, so a
 * refusal on screen and a refusal from the engine read the same, and [theRangeCodesAreTheEnginesOwn]
 * fails if the engine renames one of them.
 *
 * What this does not cover: the engine's other refusals (`PREFIX_NOT_PRIVATE`,
 * `NETWORK_NEEDS_CONFIRMATION`, `NOTICE_NOT_ACKNOWLEDGED`) depend on the subnet and the consent
 * state and are not pre-flighted here; and nothing here renders Compose.
 */
object ScanRangeInput {

    /** 47.2: one sweep is a /24, so 254 is its last usable host and 1 its first. */
    const val MIN_HOST = 1
    const val MAX_SCAN_END = 254

    /** What the field means when it is empty on load: the /24 default. Never substituted for a typed value. */
    const val DEFAULT_SCAN_END = 254

    /**
     * The engine's own names, copied character for character from `src/lib.rs` and
     * `discovery/scan_policy.rs`. The screen shows these, not a sentence of its own.
     */
    const val HOST_OUT_OF_RANGE = "HOST_OUT_OF_RANGE"
    const val RANGE_INVERTED = "RANGE_INVERTED"

    /**
     * The number the person typed, or null when the host rule refuses the text - one rule, not two.
     * Null is never replaced by a default here: the caller decides, and the screen refuses instead.
     */
    fun value(raw: String): Int? = host(raw)

    /** Null when [raw] may be swept as typed; otherwise the sentence under the end field. */
    fun error(raw: String): String? = hostError(raw, "نهاية النطاق")

    /** The same rule for the field beside it, worded for that field. */
    fun startError(raw: String): String? = hostError(raw, "بداية النطاق")

    private fun host(raw: String): Int? {
        val text = raw.trim()
        if (text.isEmpty() || !text.all { it.isDigit() }) return null
        val number = text.toIntOrNull() ?: return null
        return if (number in MIN_HOST..MAX_SCAN_END) number else null
    }

    private fun hostError(raw: String, field: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return "اكتب $field"
        if (!text.all { it.isDigit() }) return "$field رقم صحيح فقط"
        val number = text.toIntOrNull() ?: return "$field رقم صحيح فقط"
        if (number !in MIN_HOST..MAX_SCAN_END) {
            return "$HOST_OUT_OF_RANGE: $field $number خارج $MIN_HOST..$MAX_SCAN_END. " +
                "المحرّك يرفض الرقم نفسه بالاسم نفسه بدل أن يقلّصه إلى نطاق آخر"
        }
        return null
    }

    /**
     * The range as a range: a start that is not before its end cannot be swept.
     *
     * Null when either field already carries its own message: that sentence belongs under the field
     * it is about, not repeated here.
     */
    fun errorPair(startRaw: String, endRaw: String): String? {
        if (startError(startRaw) != null || error(endRaw) != null) return null
        val start = value(startRaw) ?: return null
        val end = value(endRaw) ?: return null
        if (start <= end) return null
        return "$RANGE_INVERTED: بداية النطاق $start بعد نهايته $end. " +
            "المحرّك يرفض النطاق المقلوب بالاسم نفسه بدل أن يقلبه"
    }

    /**
     * The first thing wrong with the range: the start's own message, then the end's, then the pair's.
     * One expression for the buttons to gate on, so a new field cannot be gated on two of the three.
     */
    fun rangeError(startRaw: String, endRaw: String): String? =
        startError(startRaw) ?: error(endRaw) ?: errorPair(startRaw, endRaw)
}
