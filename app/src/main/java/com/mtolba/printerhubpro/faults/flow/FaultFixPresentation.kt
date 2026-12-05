package com.mtolba.printerhubpro.faults.flow

/**
 * Every word the fault flow puts on screen about where a fix came from and where the flow stands.
 *
 * This file exists because of one requirement the user set out in his own words: a fix found on the web must be
 * visibly unconfirmed, and must never look like a fix from the error-code database. That is a claim about words, so
 * the words live here, in one place, with a test that reads them: [FaultFixPresentation.badge] is the only way the
 * screen gets the label, [isConfirmed] is the only way it decides which treatment to use, and the hand-off sentences
 * are checked to make sure nothing that means "finished" appears in them.
 *
 * The app is bilingual, so each sentence is a [Copy] with both languages rather than an English string the applier has
 * to translate later. Moving these into `strings.xml` is the applier's call; the text itself is decided here.
 */
object FaultFixPresentation {

    /** One sentence in both languages the app ships. */
    data class Copy(val en: String, val ar: String)

    /** The label for a fix curated from the vendor's documentation. */
    val vendorBadge = Copy(
        en = "From the error-code database",
        ar = "من قاعدة بيانات أكواد الأخطاء"
    )

    /**
     * The label for a fix read from the web. It says two things: where it came from, and that nobody confirmed it.
     * It deliberately does not say "suggested" or "possible", which read as the app's own advice.
     */
    val webBadge = Copy(
        en = "From the web - not confirmed by the vendor",
        ar = "من الويب - غير مؤكد من الشركة المصنعة"
    )

    /** The label the screen shows for [source]. The only way to get one. */
    fun badge(source: FaultFixSource): Copy = when (source) {
        FaultFixSource.VENDOR_DATABASE -> vendorBadge
        FaultFixSource.WEB -> webBadge
    }

    /**
     * Whether the screen may present this fix as confirmed. True for exactly one source, so a new source added later
     * cannot become confirmed by omission.
     */
    fun isConfirmed(source: FaultFixSource): Boolean = source == FaultFixSource.VENDOR_DATABASE

    /** The line above the steps. */
    fun headline(state: FaultEscalationState): Copy = when (state.stage) {
        FaultStage.DB_STEPS, FaultStage.OTHER_CANDIDATES, FaultStage.WEB ->
            Copy(en = "Try this fix", ar = "جرّب هذا الحل")

        FaultStage.WEB_LOOKUP ->
            Copy(en = "Looking for a fix", ar = "جارٍ البحث عن حل")

        FaultStage.RESOLVED ->
            Copy(en = "Fixed", ar = "تم الإصلاح")

        FaultStage.HANDOFF -> when (state.handoffReason) {
            HandoffReason.NO_INTERNET ->
                Copy(en = "No more fixes to try", ar = "لا توجد حلول أخرى للتجربة")

            HandoffReason.WEB_FOUND_NOTHING ->
                Copy(en = "No fix found", ar = "لم يتم العثور على حل")

            else ->
                Copy(en = "No more fixes to try", ar = "لا توجد حلول أخرى للتجربة")
        }
    }

    /**
     * The sentence under the headline. For the hand-off it says what is left to do, which is the vendor's support, and
     * it never suggests the fault is gone: the printer is still reporting it and only the printer can say otherwise.
     */
    fun body(state: FaultEscalationState): Copy = when (state.stage) {
        FaultStage.DB_STEPS, FaultStage.OTHER_CANDIDATES ->
            Copy(
                en = "If this does not fix it, there are more fixes to try.",
                ar = "إذا لم يحل هذا المشكلة، فهناك حلول أخرى للتجربة."
            )

        FaultStage.WEB_LOOKUP ->
            Copy(
                en = "Checking the vendor's documentation online.",
                ar = "جارٍ التحقق من وثائق الشركة المصنعة على الإنترنت."
            )

        FaultStage.WEB ->
            Copy(
                en = "This fix was read from a page and not checked against your printer.",
                ar = "هذا الحل مأخوذ من صفحة على الإنترنت ولم يتم التحقق منه على طابعتك."
            )

        FaultStage.RESOLVED ->
            Copy(
                en = "You marked this fix as working.",
                ar = "لقد حددت أن هذا الحل نجح."
            )

        FaultStage.HANDOFF -> when (state.handoffReason) {
            HandoffReason.NO_INTERNET ->
                Copy(
                    en = "Every local fix has been tried, and the printer could not be reached to search online. Contact the vendor's support.",
                    ar = "تم تجربة كل الحلول المحلية، وتعذر الوصول إلى الطابعة للبحث على الإنترنت. تواصل مع دعم الشركة المصنعة."
                )

            HandoffReason.WEB_FOUND_NOTHING ->
                Copy(
                    en = "Every local fix has been tried and the vendor's documentation has nothing for this fault. Contact the vendor's support.",
                    ar = "تم تجربة كل الحلول المحلية ولا يوجد في وثائق الشركة المصنعة ما يخص هذا العطل. تواصل مع دعم الشركة المصنعة."
                )

            else ->
                Copy(
                    en = "Every fix for this fault has been tried and none worked. Contact the vendor's support.",
                    ar = "تم تجربة كل حلول هذا العطل ولم ينجح أي منها. تواصل مع دعم الشركة المصنعة."
                )
        }
    }

    /** The word on the button that moves the flow on when the user says the fix did not work. */
    val didNotWorkButton = Copy(en = "Did not work", ar = "لم ينجح")

    /** The word on the button that says the fix worked. It is the only way into [FaultStage.RESOLVED]. */
    val workedButton = Copy(en = "That fixed it", ar = "تم الإصلاح بهذا")
}
