package com.mtolba.printerhubpro.brain.cloud

/**
 * The four ways saving or clearing an AI key can be refused, each with the sentence a person reads.
 *
 * These were four English sentences thrown as bare IllegalStateException, and the Compose toast put them on
 * screen as "فشل حفظ مفتاح الذكاء الاصطناعي: Consent is required before a key is saved." - an Arabic frame
 * around an English reason, at the one moment the person is being told what to do. A reason a person cannot
 * act on in the language they are reading is the same defect as a key shown raw, so each refusal now carries
 * a stable code and its own Arabic sentence, and the toast is chosen from the code instead of from whatever
 * the exception happened to say.
 *
 * [message] is the sentence and not the code, because the same exception crosses the Flutter bridge for the
 * settings screen, and a surface that shows the message must show Arabic rather than a token. A screen that
 * wants its own frame asks [sentence] with the code.
 *
 * Written, not compiled, not run.
 */
class AiKeyRefusal(val code: String) : IllegalStateException(sentence(code)) {
    companion object {
        /** No provider was chosen, so there is nowhere to put a key. */
        const val NO_PROVIDER = "AI_KEY_NO_PROVIDER"

        /** The provider is chosen but the consent for it has not been given, and consent comes first. */
        const val CONSENT_REQUIRED = "AI_KEY_CONSENT_REQUIRED"

        /** The secure store cannot take a new key, so saving would have claimed a store that refused. */
        const val STORE_RESET_FAILED = "AI_KEY_STORE_RESET_FAILED"

        /** The key was removed but the consent record could not be, so the permission is still on. */
        const val CONSENT_WITHDRAW_FAILED = "AI_KEY_CONSENT_WITHDRAW_FAILED"

        /** Every code this type can carry, for the test that proves each one has a sentence. */
        val codes = listOf(NO_PROVIDER, CONSENT_REQUIRED, STORE_RESET_FAILED, CONSENT_WITHDRAW_FAILED)

        /** What the person can do about it, in the language the screens are in. */
        fun sentence(code: String?): String = when (code) {
            NO_PROVIDER ->
                "لم يُختر مزوّد للذكاء الاصطناعي. اختر المزوّد أولًا ثم أدخل المفتاح."
            CONSENT_REQUIRED ->
                "لم تُمنح الموافقة على إرسال بياناتك إلى المزوّد. افتح شاشة الموافقة ووافق، ثم احفظ المفتاح."
            STORE_RESET_FAILED ->
                "تعذّر تجهيز التخزين الآمن ليقبل مفتاحًا جديدًا. أعد تشغيل التطبيق ثم حاول مرة أخرى."
            CONSENT_WITHDRAW_FAILED ->
                "مُسح المفتاح، لكن الإذن ما زال قائمًا. أعد المحاولة حتى تُسحب الموافقة."
            else ->
                "تعذّر حفظ مفتاح الذكاء الاصطناعي. حاول مرة أخرى."
        }
    }
}
