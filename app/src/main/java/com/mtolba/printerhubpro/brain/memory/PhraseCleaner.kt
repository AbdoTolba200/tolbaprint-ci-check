package com.mtolba.printerhubpro.brain.memory

/**
 * Turns a typed print request into the only form that may ever be stored: a short list of words
 * from a closed print vocabulary. Everything else is dropped, so a name, a number, an address or a
 * sentence about something else can never reach the database, whatever the PII cleaner misses.
 *
 * Steps: [PiiCleaner] first (a secret or card number refuses the whole phrase), then fold the
 * text, then keep only tokens that are in [VOCAB]. Digits never survive, except in the paper
 * names a4 and a5. A phrase is refused when fewer than half of its words were print words (it was
 * mostly something else), when no content word is left, or when it is longer than [MAX_RAW].
 *
 * The vocabulary is a plain list and can be tuned from real use. The Arabic entries are Egyptian-friendly
 * Modern Standard words and NEED NATIVE REVIEW. The realistic leak path is a vocabulary word that is also
 * a common name (or part of one): the cleaner cannot tell them apart. Review the list for that before
 * release. Already removed for this reason: على/علي (it means "on" and is also the name Ali); a test fails if
 * any vocabulary word is flagged by the name cleaner. This reduces risk; it is not an anonymization promise.
 */
object PhraseCleaner {
    const val MAX_RAW = 280
    const val MAX_TOKENS = 12

    sealed interface Result {
        data class Clean(val text: String) : Result
        data class Refused(val reason: RefuseReason) : Result
    }

    private val pii = PiiCleaner()

    fun clean(raw: String): Result {
        if (raw.isBlank()) return Result.Refused(RefuseReason.EMPTY)
        if (raw.length > MAX_RAW) return Result.Refused(RefuseReason.TOO_LONG)
        when (val c = pii.clean(raw)) {
            is CleanResult.Refused -> return Result.Refused(c.reason)
            is CleanResult.Clean -> Unit
        }
        val all = TextNorm.tokens(raw)
        if (all.isEmpty()) return Result.Refused(RefuseReason.EMPTY)
        val kept = all.filter { it in VOCAB }
        if (kept.size * 2 < all.size) return Result.Refused(RefuseReason.TOO_MUCH_REDACTED)
        if (kept.none { it in CONTENT }) return Result.Refused(RefuseReason.EMPTY)
        if (kept.size > MAX_TOKENS) return Result.Refused(RefuseReason.TOO_LONG)
        return Result.Clean(kept.joinToString(" "))
    }

    private fun fold(words: String): Set<String> =
        words.split(' ', '\n').filter { it.isNotBlank() }.flatMap { TextNorm.tokens(it) }.toSet()

    private val FUNCTION: Set<String> = fold(
        "و في من غير مش بدون دون لا زي ده دي اللي عادي المعتاد العاده " +
            "and in on of with without not no dont the a an to for please like usual regular same"
    )

    private val CONTENT: Set<String> = fold(
        "الوان ملون ملونه ابيض اسود رمادي وجهين وجه واحد واحده ناحيتين ناحيه وش وضهر ظهر ضهر " +
            "جوده عاليه عالي احسن مسوده توفير وفر الحبر حبر التونر صوره صور الصوره فوتو ورقه ورق الورقه " +
            "صغيره كبيره درج الدرج طباعه اطبع اطبعلي نسخه نسخ ملف مستند الملف المستند سريع سريعه بسرعه رخيص " +
            "ليتر ليجال حافه الحافه القصيره الطويله " +
            "color colour colored black white mono bw grayscale duplex both sides side sided two double single one " +
            "simplex short long edge high quality best draft economy save ink toner saver photo photos print " +
            "fast quick normal paper small big large cheap document file tray letter legal a4 a5 copy copies"
    )

    private val VOCAB: Set<String> = CONTENT + FUNCTION

    /** The closed vocabulary, folded. Read-only, for review and tests. */
    val vocabulary: Set<String> get() = VOCAB
}
